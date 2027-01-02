package org.skepsun.kototoro.details.ui.compose


import org.skepsun.kototoro.core.ui.compose.DetailsSectionHeader
import org.skepsun.kototoro.core.ui.compose.DetailsSectionDivider
import org.skepsun.kototoro.core.ui.compose.DetailsMetaStrip
import org.skepsun.kototoro.core.ui.compose.DetailsMetaItem
import org.skepsun.kototoro.core.ui.compose.DetailsMetadataEntry
import org.skepsun.kototoro.core.ui.compose.DetailsMetadataGrid
import org.skepsun.kototoro.core.ui.compose.ExpandableDescriptionText
import androidx.annotation.DrawableRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.skepsun.kototoro.core.ui.compose.DetailsTagChip
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStyle
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStylePolicy
import org.skepsun.kototoro.core.ui.compose.DetailsTagChips
import org.skepsun.kototoro.core.ui.compose.NovelEditorialSynopsisBody
import org.skepsun.kototoro.core.ui.compose.NovelHeroHeaderContent
import org.skepsun.kototoro.core.ui.compose.VideoHeroHeaderContent
import org.skepsun.kototoro.core.ui.compose.detailsMediaStylePolicy
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.CachedGlassShape
import com.kyant.shapes.RoundedRectangle
import org.skepsun.kototoro.R
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamMetadataCodec
import org.skepsun.kototoro.core.image.tvboxSearchCoverModel
import org.skepsun.kototoro.core.model.iconResId
import org.skepsun.kototoro.core.model.titleResId
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.FavouriteCategory
import org.skepsun.kototoro.core.ui.compose.sharedCoverMemoryCacheKey
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.LocalMaterialExpressiveComponentsEnabled
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.ext.copyToClipboard
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.core.util.ext.toLocaleOrNull
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.details.ui.model.DetailsSourceOption
import org.skepsun.kototoro.details.ui.model.DetailsSourceDisplayStrings
import org.skepsun.kototoro.details.ui.model.DetailsSourceRole
import org.skepsun.kototoro.details.ui.model.DetailsSupplementAction
import org.skepsun.kototoro.details.ui.model.HistoryInfo
import org.skepsun.kototoro.details.ui.model.VideoDetailsPlayback
import org.skepsun.kototoro.details.ui.model.LinkedTrackingItemUiModel
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.parsers.model.ContentType
import java.util.Locale

internal fun Color.detailsButtonContainerColor(): Color = withDetailsMinAlpha(0.80f)

/**
 * Bounds on the title/description expansion. Without these, a pathologically long title or
 * description (some sources return megabyte-long strings) expands to `Int.MAX_VALUE` lines
 * inside a [CompositingStrategy.Offscreen] layer, which allocates an offscreen buffer
 * proportional to the whole paragraph — crashing or freezing the details page. Real titles
 * and descriptions are well below these limits, so the caps are purely defensive. The
 * Offscreen layer is also only used while collapsed (where the bottom fade needs it): the
 * layer is what makes the oversized buffer dangerous, so an expanded text never pays for one.
 */
private const val COLLAPSED_TITLE_MAX_LINES = 3
private const val EXPANDED_TITLE_MAX_LINES = 6
private const val MAX_RENDERED_TITLE_LENGTH = 1_000
private const val MAX_RENDERED_DESCRIPTION_LENGTH = 4_000

internal fun detailsTitleMaxLines(isExpanded: Boolean): Int = if (isExpanded) {
    EXPANDED_TITLE_MAX_LINES
} else {
    COLLAPSED_TITLE_MAX_LINES
}


@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun DetailsHeader(
    mangaDetails: ContentDetails?,
    localSize: Long,
    historyInfo: HistoryInfo,
    favouriteCategories: Set<FavouriteCategory>,
    linkedTrackingItems: List<LinkedTrackingItemUiModel>,
    readingStatus: ScrobblingStatus,
    unifiedRating: Float,
    canEditUnifiedRating: Boolean,
    trackingSuggestion: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult?,
    metadataSourceOptions: List<DetailsSourceOption>,
    readingSourceOptions: List<DetailsSourceOption>,
    supplementalMetadataProperties: List<Pair<String, String>>,
    supplementalActions: List<DetailsSupplementAction>,
    resolvedContentType: ContentType?,
    metadataLanguageCode: String?,
    readingLanguageCode: String?,
    translatedTitle: String?,
    translatedDescription: String?,
    isShowingTranslation: Boolean,
    panoramaEnabled: Boolean,
    showSummaryCards: Boolean,
    summaryCardBackdrop: Backdrop?,
    settings: AppSettings,
    collapseProgressProvider: () -> Float,
    coverVisualAlphaProvider: () -> Float,
    coverUrl: String?,
    fallbackCoverUrl: String?,
    sharedElementKey: String? = null,
    showWorkActions: Boolean = true,
    isWideAdaptiveLayout: Boolean = false,
    mediaStylePolicy: DetailsMediaStylePolicy = detailsMediaStylePolicy(resolvedContentType?.name),
    videoPlayback: VideoDetailsPlayback?,
    videoPlaybackCardColor: Color,
    canPlayVideo: Boolean = false,
    canPlayFromFirst: Boolean = false,
    canPlayIncognito: Boolean = false,
    onPlayClick: () -> Unit = {},
    onPlayFromFirstClick: () -> Unit = {},
    onPlayIncognitoClick: () -> Unit = {},
    outerHorizontalPadding: Dp = AppLayoutTokens.screenHorizontalPadding,
    onInfoCardBoundsSync: (Float, Float) -> Unit,
    onCoverClick: (String?) -> Unit,
    onFavoriteClick: () -> Unit,
    onFavoriteLongClick: (() -> Unit)? = null,
    onSourceClick: (ContentSource) -> Unit,
    onTrackingSourceClick: (DetailsSourceOption) -> Unit,
    onOpenTrackingDiscover: (ScrobblerService) -> Unit,
    onOpenMetadataSourceSheet: () -> Unit,
    onOpenReadingSourceSheet: () -> Unit,
    onOpenChapters: () -> Unit,
    onOpenSupplementalAction: (DetailsSupplementAction) -> Unit,
    onAuthorClick: (String) -> Unit,
    onTagClick: (ContentTag) -> Unit,
    onOpenLinkedTracking: (LinkedTrackingItemUiModel) -> Unit,
    onManageLinkedTracking: (LinkedTrackingItemUiModel) -> Unit,
    onUpdateLinkedTrackingStatus: (LinkedTrackingItemUiModel, ScrobblingStatus) -> Unit,
    onUpdateReadingStatus: (ScrobblingStatus) -> Unit,
    onUpdateUnifiedRating: (Float) -> Unit,
    /** The score the meta strip leads with (the community mean when known), also displayed in the discussion button. */
    metaRatingValue: String? = null,
    hasCommunityRating: Boolean = false,
    trackerCommentCount: Int = 0,
    trackerReviewCount: Int = 0,
    onOpenRatingAndCommentsSheet: (() -> Unit)? = null,
    onRemoveLinkedTracking: (org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult) -> Unit,
    onBindTrackingSuggestion: (org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult) -> Unit,
    onOpenTrackingSuggestion: (org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult) -> Unit,
    onIgnoreTrackingSuggestion: (org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult, org.skepsun.kototoro.details.ui.SuggestionDismissal) -> Unit,
    onManageTrackingSuggestion: (org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult) -> Unit,
) {
    val context = LocalContext.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    val effectiveShowSummaryCards = showSummaryCards || isPureEdition
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val isDarkTheme = MaterialTheme.colorScheme.isDarkTheme()
    val immersiveTitleColor = if (isDarkTheme) Color.White else Color.Black
    val content = mangaDetails?.toContent()
    val originalTitle = content?.title.orEmpty()
    val displayTitle = translatedTitle ?: originalTitle
    val titleForDisplay = displayTitle.take(MAX_RENDERED_TITLE_LENGTH)
    val displayDescription = translatedDescription ?: mangaDetails?.description?.toString().orEmpty()
    val fallbackDescription = stringResource(R.string.no_description)
    val scrobblingStatuses = stringArrayResource(R.array.scrobbling_statuses)
    val defaultLocale = Locale.getDefault()
    val primaryAuthor = content?.authors?.firstOrNull { it.isNotBlank() }
    val author = primaryAuthor ?: stringResource(R.string.unknown_author)
    val hasKnownAuthor = primaryAuthor != null
    val originalLanguage = metadataLanguageCode
        ?.toLocaleOrNull()
        ?.getDisplayName(defaultLocale)
        ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(defaultLocale) else it.toString() }
        .orEmpty()
    val readingLanguage = readingLanguageCode
        ?.toLocaleOrNull()
        ?.getDisplayName(defaultLocale)
        ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(defaultLocale) else it.toString() }
        .orEmpty()
    // Chapters read to the end, like the update tracker counts them. The chapter being read is not included; the
    // progress bar and the continue button say where the reader is.
    val readProgress = historyInfo.readProgress
    val chapterProgressLabel = when {
        readProgress != null -> "${readProgress.finished}/${historyInfo.totalChapters}"
        historyInfo.totalChapters > 0 -> "0/${historyInfo.totalChapters}"
        else -> "-"
    }
    val isFavourite = favouriteCategories.isNotEmpty()
    val contentRating = content?.contentRating
    val alternateTitles = remember(isShowingTranslation, originalTitle, displayTitle, content?.altTitles) {
        detailsAlternateTitles(displayTitle, originalTitle.takeIf { isShowingTranslation }, content?.altTitles.orEmpty())
    }
    var showAlternateTitles by rememberSaveable(content?.id) { mutableStateOf(false) }
    if (showAlternateTitles && alternateTitles.isNotEmpty()) {
        DetailsAlternateTitlesSheet(
            titles = alternateTitles,
            onCopy = { context.copyToClipboard(it, it) },
            onDismissRequest = { showAlternateTitles = false },
        )
    }
    val alternateTitlesText = remember(alternateTitles) { alternateTitles.joinToString(" / ") }
    val ratingLabel = remember(content?.hasRating, content?.rating, defaultLocale) {
        content
            ?.takeIf { it.hasRating }
            ?.let { String.format(defaultLocale, "%.1f", it.rating * 10f) }
    }
    val state = content?.state
    val localContent = mangaDetails?.local
    val onDeviceSizeLabel = localSize
        .takeIf { it > 0L }
        ?.let { Formatter.formatFileSize(context, it) }
    val metadataSourceOption = metadataSourceOptions.firstOrNull { it.isSelected } ?: metadataSourceOptions.firstOrNull()
    val readingSourceOption = readingSourceOptions.firstOrNull { it.isSelected } ?: readingSourceOptions.firstOrNull()
    val visibleTrackingSuggestion = trackingSuggestion?.takeUnless { suggestion ->
        linkedTrackingItems.any { linked ->
            linked.service == suggestion.service && linked.remoteId == suggestion.remoteId
        }
    }
    val readingSourceLabelRes = when (resolvedContentType) {
        ContentType.VIDEO,
        ContentType.HENTAI_VIDEO -> R.string.details_playback_source
        else -> R.string.details_reading_source
    }
    val metadataDisplayModel = metadataSourceOption?.resolveDisplayModel(
        role = DetailsSourceRole.METADATA,
        currentContent = content,
        linkedTrackingItem = metadataSourceOption.trackingService?.let { service ->
            linkedTrackingItems.firstOrNull {
                it.service == service && it.remoteId == metadataSourceOption.remoteId
            }
        },
        strings = DetailsSourceDisplayStrings(
            unavailableText = stringResource(R.string.details_metadata_binding_unavailable),
            metadataBindingLabel = stringResource(R.string.details_entity_metadata_binding),
            readingSourceLabel = stringResource(R.string.details_reading_source),
        ),
        isSelected = true,
    )
    val readingDisplayModel = if (showWorkActions) {
        readingSourceOption?.resolveDisplayModel(
            role = DetailsSourceRole.READING_SOURCE,
            currentContent = content,
            linkedTrackingItem = null,
            strings = DetailsSourceDisplayStrings(
                unavailableText = stringResource(R.string.details_reading_source_unavailable),
                metadataBindingLabel = stringResource(R.string.details_entity_metadata_binding),
                readingSourceLabel = stringResource(readingSourceLabelRes),
            ),
            isSelected = true,
        )
    } else {
        null
    }
    val visibleSupplementalMetadataProperties = remember(supplementalMetadataProperties) {
        supplementalMetadataProperties.filter { (label, value) -> label.isNotBlank() && value.isNotBlank() }
    }
    val hasSupplementalMetadataDescription = showWorkActions &&
        metadataSourceOption?.trackingService != null &&
        visibleSupplementalMetadataProperties.isNotEmpty()

    // Video extensions can provide both a portrait poster and a separate panorama. Keep the
    // portrait in the frame; the screen independently uses largeCoverUrl for its backdrop.
    val posterCandidates = if (mediaStylePolicy.useVideoHeroBackdrop) {
        listOf(fallbackCoverUrl, coverUrl)
    } else {
        listOf(coverUrl, fallbackCoverUrl)
    }
    val usablePosterUrls = remember(posterCandidates) {
        posterCandidates.mapNotNull { it?.takeIfUsableImageUri() }.distinct()
    }
    val normalizedCoverUrl = usablePosterUrls.firstOrNull()
    val normalizedFallbackCoverUrl = usablePosterUrls.getOrNull(1)
    var hasCoverLoadFailed by remember(usablePosterUrls) { mutableStateOf(false) }
    val currentCoverUrl = if (hasCoverLoadFailed && normalizedFallbackCoverUrl != null) {
        normalizedFallbackCoverUrl
    } else {
        normalizedCoverUrl
    }

    var isDescriptionExpanded by remember(settings.isDescriptionExpanded) { mutableStateOf(settings.isDescriptionExpanded) }
    var isTitleExpanded by rememberSaveable(displayTitle) { mutableStateOf(false) }
    var canExpandTitle by remember(displayTitle) { mutableStateOf(false) }
    val description = displayDescription.ifBlank { fallbackDescription }
    val descriptionForDisplay = description.take(MAX_RENDERED_DESCRIPTION_LENGTH)
    val collapsedDescriptionMaxLines = 3
    var isSupplementalMetadataSelected by rememberSaveable(
        metadataSourceOption?.key,
        hasSupplementalMetadataDescription,
    ) {
        mutableStateOf(false)
    }
    val coverModel = remember(content?.source?.name, content?.url, currentCoverUrl) {
        when {
            currentCoverUrl != null -> {
                val cacheKey = sharedCoverMemoryCacheKey(
                    sourceName = content?.source?.name,
                    ownerKey = content?.url,
                    url = currentCoverUrl,
                )
                ImageRequest.Builder(context)
                    .data(currentCoverUrl)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .apply { content?.let { mangaExtra(it) } }
                    .build()
            }
            content?.url?.startsWith("tvbox://item/") == true -> {
                val fallbackCacheKey = sharedCoverMemoryCacheKey(
                    sourceName = content.source.name,
                    ownerKey = content.url,
                    url = "tvbox-search-cover:${content.url}",
                )
                ImageRequest.Builder(context)
                    .data(tvboxSearchCoverModel(content))
                    .memoryCacheKey(fallbackCacheKey)
                    .diskCacheKey(fallbackCacheKey)
                    .crossfade(false)
                    .mangaExtra(content)
                    .build()
            }
            else -> null
        }
    }
    val isNsfw = content?.isNsfw() == true
    val renderCinemaHero = mediaStylePolicy.useCenteredHeroHeader && panoramaEnabled
    val authorClick: (() -> Unit)? = primaryAuthor?.let { name -> { onAuthorClick(name) } }
    // The score sits on the cover badge; the sheet has the breakdown.
    val headerRating = metaRatingValue ?: ratingLabel
    val totalTrackerComments = trackerCommentCount + trackerReviewCount
    val ratingButton: @Composable (Dp) -> Unit = { height ->
        if (onOpenRatingAndCommentsSheet != null) {
            DetailsCompactRatingCommentsButton(
                ratingText = headerRating ?: linkedTrackingItems.firstNotNullOfOrNull { it.communityScore }
                    ?.let { String.format(defaultLocale, "%.1f", it) },
                discussionCount = totalTrackerComments,
                hasUserRating = hasCommunityRating || unifiedRating > 0f,
                buttonHeight = height,
                onClick = onOpenRatingAndCommentsSheet,
            )
        }
    }

    val stateLabel = state?.let { stringResource(it.titleResId) } ?: stringResource(R.string.unknown)
    val videoSourceMetadata = remember(renderCinemaHero, content?.source, content?.sourceData) {
        content?.takeIf { renderCinemaHero && it.source is CloudstreamSource }
            ?.let { CloudstreamMetadataCodec.decodeContent(it.sourceData) }
    }
    val suppliedYear = videoSourceMetadata?.year?.takeIf { it > 0 }?.toString()
    val suppliedRuntime = videoSourceMetadata?.durationMinutes?.takeIf { it > 0 }?.let { minutes ->
        when {
            minutes < 60 -> stringResource(R.string.stats_duration_minutes, minutes)
            minutes % 60 == 0 -> stringResource(R.string.stats_duration_hours, minutes / 60)
            else -> stringResource(R.string.stats_duration_hours_minutes, minutes / 60, minutes % 60)
        }
    }
    val videoMetadataSummary = listOfNotNull(
        suppliedYear,
        suppliedRuntime,
        stateLabel.takeIf { state != null },
        chapterProgressLabel.takeIf { it != "-" },
    ).joinToString(" · ")
    val playActionLabel = if (videoPlayback?.history != null) {
        stringResource(R.string._continue_play)
    } else {
        stringResource(R.string.details_start_playing)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = outerHorizontalPadding,
                vertical = 12.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (renderCinemaHero) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val sidePosterWidth = (maxWidth * 0.29f).coerceIn(84.dp, 108.dp)
                VideoHeroHeaderContent(
                titleModifier = Modifier.detailsReveal(RevealGroup.Title),
                actionsModifier = { Modifier.detailsReveal(RevealGroup.Metadata) },
                title = titleForDisplay,
                alternateTitlesText = alternateTitlesText,
                alternateTitlesSlot = { color ->
                    DetailsAlternateTitlesRow(alternateTitlesText, color) { showAlternateTitles = true }
                },
                metadataSummary = videoMetadataSummary,
                heroClearanceHeight = when {
                    coverModel == null && sharedElementKey == null -> 0.dp
                    isWideAdaptiveLayout -> 96.dp
                    else -> 116.dp
                },
                titleColor = immersiveTitleColor,
                secondaryTextColor = immersiveTitleColor.copy(alpha = 0.78f),
                onMetadataClick = onOpenChapters,
                onHeroBoundsChanged = onInfoCardBoundsSync,
                sidePosterSlot = if (coverModel != null || sharedElementKey != null) {
                    {
                        DetailsCoverFrame(
                            coverModel = coverModel,
                            contentDescription = displayTitle,
                            showNsfwBadge = isNsfw,
                            sourceName = content?.source?.name,
                            ownerKey = content?.url,
                            coverUrl = currentCoverUrl,
                            sharedElementKey = sharedElementKey,
                            topBadgeText = headerRating,
                            topBadgeIconRes = R.drawable.ic_star_small,
                            onTopBadgeClick = onOpenRatingAndCommentsSheet,
                            onClick = { onCoverClick(currentCoverUrl) },
                            onState = { state ->
                                if (state is coil3.compose.AsyncImagePainter.State.Error) {
                                    hasCoverLoadFailed = true
                                }
                            },
                            modifier = Modifier.width(sidePosterWidth),
                        )
                    }
                } else {
                    null
                },
                sourceChips = {
                    if (metadataDisplayModel != null || readingDisplayModel != null) {
                        DetailsSourceSummaryRow(
                            metadataDisplayModel = metadataDisplayModel,
                            readingDisplayModel = readingDisplayModel,
                            onMetadataIconClick = {
                                when {
                                    metadataSourceOption?.source != null -> onSourceClick(metadataSourceOption.source)
                                    metadataSourceOption?.trackingService != null -> onTrackingSourceClick(metadataSourceOption)
                                }
                            },
                            onMetadataNameClick = onOpenMetadataSourceSheet,
                            onReadingIconClick = {
                                when {
                                    readingSourceOption?.source != null -> onSourceClick(readingSourceOption.source)
                                    readingSourceOption?.trackingService != null -> onTrackingSourceClick(readingSourceOption)
                                }
                            },
                            onReadingNameClick = onOpenReadingSourceSheet,
                        )
                    }
                    supplementalActions.forEach { action ->
                        SuggestionChip(
                            onClick = { onOpenSupplementalAction(action) },
                            modifier = Modifier.tvFocusable(shape = RoundedCornerShape(999.dp), addFocusTarget = false),
                            label = { Text(action.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.42f),
                            ),
                            border = SuggestionChipDefaults.suggestionChipBorder(
                                enabled = true,
                                borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            ),
                        )
                    }
                },
                primaryPlayAction = {
                    if (showWorkActions) {
                        VideoDetailsResumeCard(
                            playback = videoPlayback,
                            content = content,
                            containerColor = videoPlaybackCardColor,
                        ) {
                            VideoDetailsPlayButtonRow(
                                playLabel = playActionLabel,
                                enabled = canPlayVideo,
                                showPlayFromFirst = videoPlayback?.history != null && canPlayFromFirst,
                                showIncognito = canPlayIncognito,
                                onPlayClick = onPlayClick,
                                onPlayFromFirstClick = onPlayFromFirstClick,
                                onIncognitoClick = onPlayIncognitoClick,
                            )
                        }
                    }
                },
                quickActions = {
                    DetailsHeaderIconButton(
                        iconRes = R.drawable.ic_copy,
                        onClick = {
                            context.copyToClipboard(displayTitle, displayTitle)
                            Toast.makeText(context, R.string.details_title_copied, Toast.LENGTH_SHORT).show()
                        },
                        contentDescription = stringResource(R.string.details_copy_title),
                        buttonSize = 36.dp,
                        iconSize = 18.dp,
                    )
                    if (showWorkActions) {
                        DetailsHeaderIconButton(
                            iconRes = if (isFavourite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                            onClick = onFavoriteClick,
                            onLongClick = onFavoriteLongClick,
                            filled = isFavourite,
                            buttonSize = 36.dp,
                            iconSize = 18.dp,
                        )
                    }
                    ratingButton(36.dp)
                    if (showWorkActions) {
                        ReadingStatusChip(
                            status = readingStatus,
                            scrobblingStatuses = scrobblingStatuses,
                            linkedTrackingItems = linkedTrackingItems,
                            onUpdateStatus = onUpdateReadingStatus,
                            chipHeight = 36.dp,
                        )
                    }
                },
                )
            }
        } else if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
            val novelMetadataLine = remember(stateLabel, chapterProgressLabel) {
                listOfNotNull(
                    stateLabel,
                    chapterProgressLabel.takeIf { it != "-" },
                ).joinToString(" · ")
            }
            val novelAuthorsText = remember(content?.authors, primaryAuthor) {
                val authorList = content?.authors.orEmpty().filter { it.isNotBlank() }
                if (authorList.isNotEmpty()) authorList.joinToString(", ")
                else primaryAuthor.orEmpty()
            }
            NovelHeroHeaderContent(
                titleModifier = Modifier.detailsReveal(RevealGroup.Title),
                title = titleForDisplay,
                authorText = novelAuthorsText,
                alternateTitlesText = alternateTitlesText,
                alternateTitlesSlot = { color ->
                    DetailsAlternateTitlesRow(alternateTitlesText, color) { showAlternateTitles = true }
                },
                bookMetadataLine = novelMetadataLine,
                titleColor = if (panoramaEnabled) immersiveTitleColor else MaterialTheme.colorScheme.onSurface,
                secondaryTextColor = if (panoramaEnabled) {
                    immersiveTitleColor.copy(alpha = 0.78f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                onAuthorClick = primaryAuthor?.let { authorName -> { onAuthorClick(authorName) } },
                modifier = Modifier.graphicsLayer {
                    val textCollapseProgress = ((collapseProgressProvider() - 0.08f) / 0.44f).coerceIn(0f, 1f)
                    alpha = 1f - textCollapseProgress
                },
                coverSlot = {
                    DetailsCoverFrame(
                        coverModel = coverModel,
                        contentDescription = displayTitle,
                        showNsfwBadge = isNsfw,
                        sourceName = content?.source?.name,
                        ownerKey = content?.url,
                        coverUrl = currentCoverUrl,
                        sharedElementKey = sharedElementKey,
                        topBadgeText = null,
                        topBadgeIconRes = R.drawable.ic_star_small,
                        isBookCover = true,
                        onClick = { onCoverClick(currentCoverUrl) },
                        onState = { state ->
                            if (state is coil3.compose.AsyncImagePainter.State.Error) {
                                hasCoverLoadFailed = true
                            }
                        },
                        modifier = Modifier.graphicsLayer {
                            val coverCollapseProgress = (collapseProgressProvider() / 0.48f).coerceIn(0f, 1f)
                            alpha = (1f - coverCollapseProgress) * coverVisualAlphaProvider().coerceIn(0f, 1f)
                        },
                    )
                },
                titleExtraSlot = {
                    SelectionContainer(
                        modifier = Modifier
                            .focusProperties { if (isTvPresentation) canFocus = false }
                            .fillMaxWidth(),
                    ) {
                        Text(
                            text = titleForDisplay,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 27.sp,
                            ),
                            color = if (panoramaEnabled) {
                                immersiveTitleColor
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isPureEdition) Modifier else Modifier.animateContentSize())
                                .tvFocusable(
                                    shape = RoundedCornerShape(8.dp),
                                    enabled = canExpandTitle,
                                    addFocusTarget = false,
                                )
                                .clickable(enabled = canExpandTitle) {
                                    isTitleExpanded = !isTitleExpanded
                                },
                            maxLines = detailsTitleMaxLines(isTitleExpanded),
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { textLayoutResult ->
                                val hasCollapsedOverflow = textLayoutResult.hasVisualOverflow ||
                                    textLayoutResult.lineCount > COLLAPSED_TITLE_MAX_LINES
                                if (canExpandTitle != hasCollapsedOverflow) {
                                    canExpandTitle = hasCollapsedOverflow
                                }
                            },
                        )
                    }
                },
                sourceChipsSlot = {
                    if (metadataDisplayModel != null || readingDisplayModel != null) {
                        DetailsSourceSummaryRow(
                            metadataDisplayModel = metadataDisplayModel,
                            readingDisplayModel = readingDisplayModel,
                            onMetadataIconClick = {
                                when {
                                    metadataSourceOption?.source != null -> onSourceClick(metadataSourceOption.source)
                                    metadataSourceOption?.trackingService != null -> onTrackingSourceClick(metadataSourceOption)
                                }
                            },
                            onMetadataNameClick = onOpenMetadataSourceSheet,
                            onReadingIconClick = {
                                when {
                                    readingSourceOption?.source != null -> onSourceClick(readingSourceOption.source)
                                    readingSourceOption?.trackingService != null -> onTrackingSourceClick(readingSourceOption)
                                }
                            },
                            onReadingNameClick = onOpenReadingSourceSheet,
                        )
                    }
                    supplementalActions.forEach { action ->
                        SuggestionChip(
                            onClick = { onOpenSupplementalAction(action) },
                            modifier = Modifier.tvFocusable(shape = RoundedCornerShape(999.dp), addFocusTarget = false),
                            label = { Text(action.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.42f),
                            ),
                            border = SuggestionChipDefaults.suggestionChipBorder(
                                enabled = true,
                                borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            ),
                        )
                    }
                },
                quickActionsSlot = {
                    DetailsHeaderIconButton(
                        iconRes = R.drawable.ic_copy,
                        onClick = {
                            context.copyToClipboard(displayTitle, displayTitle)
                            Toast.makeText(context, R.string.details_title_copied, Toast.LENGTH_SHORT).show()
                        },
                        contentDescription = stringResource(R.string.details_copy_title),
                        buttonSize = 32.dp,
                        iconSize = 17.dp,
                    )
                    if (showWorkActions) {
                        DetailsHeaderIconButton(
                            iconRes = if (isFavourite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                            onClick = onFavoriteClick,
                            onLongClick = onFavoriteLongClick,
                            filled = isFavourite,
                            buttonSize = 32.dp,
                            iconSize = 17.dp,
                        )
                    }
                    ratingButton(32.dp)
                    if (showWorkActions) {
                        ReadingStatusChip(
                            status = readingStatus,
                            scrobblingStatuses = scrobblingStatuses,
                            linkedTrackingItems = linkedTrackingItems,
                            onUpdateStatus = onUpdateReadingStatus,
                        )
                    }
                },
            )
        } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            DetailsCoverFrame(
                coverModel = coverModel,
                contentDescription = displayTitle,
                showNsfwBadge = isNsfw,
                sourceName = content?.source?.name,
                ownerKey = content?.url,
                coverUrl = currentCoverUrl,
                sharedElementKey = sharedElementKey,
                // The score rides on the cover so the action row under the title stays short enough to fit (#761).
                topBadgeText = headerRating,
                topBadgeIconRes = R.drawable.ic_star_small,
                onTopBadgeClick = onOpenRatingAndCommentsSheet,
                onClick = { onCoverClick(currentCoverUrl) },
                onState = { state ->
                    if (state is coil3.compose.AsyncImagePainter.State.Error) {
                        hasCoverLoadFailed = true
                    }
                },
                modifier = Modifier
                    .graphicsLayer {
                        val coverCollapseProgress = (collapseProgressProvider() / 0.48f).coerceIn(0f, 1f)
                        alpha = (1f - coverCollapseProgress) * coverVisualAlphaProvider().coerceIn(0f, 1f)
                    },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .detailsReveal(RevealGroup.Title)
                    .graphicsLayer {
                        val textCollapseProgress = ((collapseProgressProvider() - 0.08f) / 0.44f).coerceIn(0f, 1f)
                        alpha = 1f - textCollapseProgress
                    },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SelectionContainer(
                    modifier = Modifier
                        // `SelectionContainer` 自己就是一个没有环的焦点目标（键盘选区要能拿到焦点），
                        // 遥控器从顶栏往下按会先掉进它，画面上的环凭空消失。电视上没有鼠标选区，直接跳过。
                        .focusProperties { if (isTvPresentation) canFocus = false }
                        .fillMaxWidth(),
                ) {
                    Text(
                        text = titleForDisplay,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 27.sp,
                        ),
                        color = if (panoramaEnabled) {
                            immersiveTitleColor
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (isPureEdition) Modifier else Modifier.animateContentSize())
                            .then(
                                if (canExpandTitle && !isTitleExpanded) {
                                    Modifier
                                        .graphicsLayer {
                                            compositingStrategy = CompositingStrategy.Offscreen
                                        }
                                        .drawWithContent {
                                            drawContent()
                                            drawRect(
                                                brush = Brush.verticalGradient(
                                                    colors = listOf(Color.Black, Color.Transparent),
                                                    startY = size.height * 0.62f,
                                                    endY = size.height,
                                                ),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                } else {
                                    Modifier
                                },
                            )
                            .tvFocusable(
                                shape = RoundedCornerShape(8.dp),
                                enabled = canExpandTitle,
                                addFocusTarget = false,
                            )
                            .clickable(enabled = canExpandTitle) {
                                isTitleExpanded = !isTitleExpanded
                            },
                        maxLines = detailsTitleMaxLines(isTitleExpanded),
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { textLayoutResult ->
                            val hasCollapsedOverflow = textLayoutResult.hasVisualOverflow ||
                                textLayoutResult.lineCount > COLLAPSED_TITLE_MAX_LINES
                            if (canExpandTitle != hasCollapsedOverflow) {
                                canExpandTitle = hasCollapsedOverflow
                            }
                        },
                    )
                }
                if (alternateTitlesText.isNotEmpty()) {
                    DetailsAlternateTitlesRow(
                        text = alternateTitlesText,
                        color = if (panoramaEnabled) immersiveTitleColor.copy(alpha = 0.82f)
                            else MaterialTheme.colorScheme.onSurface,
                        onClick = { showAlternateTitles = true },
                    )
                }
                DetailsPartHost(DetailsPart.Facts) {
                    if (metadataDisplayModel != null || readingDisplayModel != null) {
                        DetailsSourceSummaryRow(
                            metadataDisplayModel = metadataDisplayModel,
                            readingDisplayModel = readingDisplayModel,
                            onMetadataIconClick = {
                                when {
                                    metadataSourceOption?.source != null -> onSourceClick(metadataSourceOption.source)
                                    metadataSourceOption?.trackingService != null -> onTrackingSourceClick(metadataSourceOption)
                                }
                            },
                            onMetadataNameClick = onOpenMetadataSourceSheet,
                            onReadingIconClick = {
                                when {
                                    readingSourceOption?.source != null -> onSourceClick(readingSourceOption.source)
                                    readingSourceOption?.trackingService != null -> onTrackingSourceClick(readingSourceOption)
                                }
                            },
                            onReadingNameClick = onOpenReadingSourceSheet,
                        )
                    }
                    if (supplementalActions.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(supplementalActions, key = { it.title + it.url }) { action ->
                                SuggestionChip(
                                    onClick = { onOpenSupplementalAction(action) },
                                    modifier = Modifier.tvFocusable(shape = RoundedCornerShape(999.dp), addFocusTarget = false),
                                    label = { Text(action.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(
                                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.42f),
                                    ),
                                    border = SuggestionChipDefaults.suggestionChipBorder(
                                        enabled = true,
                                        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                    ),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .graphicsLayer {
                                val actionsCollapseProgress =
                                    ((collapseProgressProvider() - 0.18f) / 0.36f).coerceIn(0f, 1f)
                                alpha = 1f - actionsCollapseProgress
                            }
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DetailsHeaderIconButton(
                            iconRes = R.drawable.ic_copy,
                            onClick = {
                                context.copyToClipboard(displayTitle, displayTitle)
                                Toast.makeText(context, R.string.details_title_copied, Toast.LENGTH_SHORT).show()
                            },
                            contentDescription = stringResource(R.string.details_copy_title),
                            buttonSize = 32.dp,
                            iconSize = 17.dp,
                        )
                        if (showWorkActions) {
                            DetailsHeaderIconButton(
                                iconRes = if (isFavourite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                                onClick = onFavoriteClick,
                                onLongClick = onFavoriteLongClick,
                                filled = isFavourite,
                                buttonSize = 32.dp,
                                iconSize = 17.dp,
                            )
                        }
                        ratingButton(32.dp)
                        if (showWorkActions) {
                            ReadingStatusChip(
                                status = readingStatus,
                                scrobblingStatuses = scrobblingStatuses,
                                linkedTrackingItems = linkedTrackingItems,
                                onUpdateStatus = onUpdateReadingStatus,
                            )
                        }
                    }
                }
            }
        }
        }

        DetailsPartHost(DetailsPart.Facts) {
            // The cinema hero already displays its own metadata and progress.
            if (!renderCinemaHero) {
                val factsModifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInRoot()
                        onInfoCardBoundsSync(bounds.top, bounds.bottom)
                    }
                    .detailsReveal(RevealGroup.Metadata)
                val stateFact = DetailsMetaItem(
                    value = stateLabel,
                    label = stringResource(R.string.state),
                    valueMuted = state == null,
                )
                val chapterFact = DetailsMetaItem(
                    value = if (effectiveShowSummaryCards || historyInfo.history != null) {
                        chapterProgressLabel
                    } else {
                        historyInfo.totalChapters.takeIf { it > 0 }?.toString() ?: "-"
                    },
                    label = stringResource(R.string.chapters),
                    onClick = onOpenChapters.takeIf { !effectiveShowSummaryCards || showWorkActions },
                )
                // A novel's header already names the author under the title.
                val authorFact = if ((content != null || effectiveShowSummaryCards) && mediaStylePolicy.style != DetailsMediaStyle.NOVEL) {
                    DetailsMetaItem(
                        value = author,
                        label = stringResource(R.string.author),
                        onClick = authorClick,
                        valueMuted = !hasKnownAuthor,
                    )
                } else {
                    null
                }
                val languageFact = readingLanguage.ifBlank { originalLanguage }.takeIf { it.isNotBlank() }?.let { language ->
                    DetailsMetaItem(value = language, label = stringResource(R.string.language))
                }
                val deviceFact = if (localContent != null || localSize > 0L) {
                    DetailsMetaItem(value = onDeviceSizeLabel ?: "-", label = stringResource(R.string.on_device))
                } else {
                    null
                }
                if (effectiveShowSummaryCards) {
                    DetailsSummaryCard(panoramaEnabled, summaryCardBackdrop, modifier = factsModifier) {
                        val displayedLanguage = languageFact ?: DetailsMetaItem(
                            value = stringResource(R.string.unknown),
                            label = stringResource(R.string.language),
                            valueMuted = true,
                        )
                        Column(
                            modifier = Modifier.padding(
                                horizontal = if (isPureEdition) 11.dp else 12.dp,
                                vertical = if (isPureEdition) 8.dp else 9.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(if (isPureEdition) 6.dp else 8.dp),
                        ) {
                            DetailsMetadataGrid(
                                entries = listOfNotNull(
                                    authorFact?.asMetadataEntry(R.drawable.ic_info_outline),
                                    stateFact.asMetadataEntry(state?.iconResId ?: R.drawable.ic_info_outline),
                                    displayedLanguage.asMetadataEntry(R.drawable.ic_language),
                                    chapterFact.asMetadataEntry(R.drawable.ic_book_page),
                                    deviceFact?.asMetadataEntry(R.drawable.ic_download),
                                ),
                            )
                            DetailsSummaryProgress(historyInfo.percent)
                        }
                    }
                } else {
                    DetailsMetaStrip(
                        items = listOfNotNull(stateFact, chapterFact, authorFact, languageFact, deviceFact),
                        contentColor = if (panoramaEnabled) immersiveTitleColor else MaterialTheme.colorScheme.onSurface,
                        modifier = factsModifier,
                    )
                }
            }

            LinkedTrackingStrip(
                items = linkedTrackingItems,
                scrobblingStatuses = scrobblingStatuses,
                isVideo = resolvedContentType == ContentType.VIDEO || resolvedContentType == ContentType.HENTAI_VIDEO,
                onItemClick = onManageLinkedTracking,
                onManageClick = onOpenMetadataSourceSheet,
                modifier = Modifier.detailsReveal(RevealGroup.Metadata),
            )

            visibleTrackingSuggestion?.let { suggestion ->
                TrackingSuggestionRow(
                    modifier = Modifier.detailsReveal(RevealGroup.Metadata),
                    match = suggestion,
                    isRead = resolvedContentType != ContentType.VIDEO && resolvedContentType != ContentType.HENTAI_VIDEO,
                    onBindClick = { onBindTrackingSuggestion(suggestion) },
                    onOpenClick = { onOpenTrackingSuggestion(suggestion) },
                    onIgnoreClick = { onIgnoreTrackingSuggestion(suggestion, it) },
                    onViewAll = { onManageTrackingSuggestion(suggestion) },
                )
            }
        }

        DetailsPartHost(DetailsPart.Description) {
            if (!effectiveShowSummaryCards) {
                DetailsSectionDivider(
                    horizontalPadding = 0.dp,
                    modifier = Modifier.detailsReveal(RevealGroup.Description).padding(top = 4.dp),
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val descriptionContent: @Composable () -> Unit = {
                    val toggle: @Composable () -> Unit = {
                        if (hasSupplementalMetadataDescription) {
                            DetailsViewToggle(
                                isSupplementalMetadataSelected = isSupplementalMetadataSelected,
                                onSelect = { isSupplementalMetadataSelected = it },
                                wrapLabels = effectiveShowSummaryCards,
                            )
                        }
                    }
                    val headingText = stringResource(R.string.description)
                    if (effectiveShowSummaryCards) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().heightIn(min = if (isPureEdition) 32.dp else 40.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = headingText,
                                modifier = Modifier.padding(end = 8.dp),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            toggle()
                        }
                    } else {
                        DetailsSectionHeader(title = headingText) { toggle() }
                    }
                    if (isSupplementalMetadataSelected && hasSupplementalMetadataDescription) {
                        SupplementalMetadataDescription(properties = visibleSupplementalMetadataProperties)
                    } else {
                        SelectionContainer(
                            // 简介的选区容器在电视上同样是看不见的停靠点。
                            modifier = Modifier.focusProperties {
                                if (isTvPresentation) canFocus = false
                            },
                        ) {
                            if (mediaStylePolicy.style == DetailsMediaStyle.NOVEL) {
                                NovelEditorialSynopsisBody(
                                    text = descriptionForDisplay,
                                    expanded = isDescriptionExpanded,
                                    onExpandedChange = { isDescriptionExpanded = it },
                                    collapsedMaxLines = collapsedDescriptionMaxLines,
                                )
                            } else {
                                ExpandableDescriptionText(
                                    text = descriptionForDisplay,
                                    expanded = isDescriptionExpanded,
                                    onExpandedChange = { isDescriptionExpanded = it },
                                    collapsedMaxLines = collapsedDescriptionMaxLines,
                                )
                            }
                        }
                    }
                }
                if (effectiveShowSummaryCards) {
                    DetailsSummaryCard(
                        panoramaEnabled,
                        summaryCardBackdrop,
                        modifier = Modifier.fillMaxWidth().detailsReveal(RevealGroup.Description),
                    ) {
                        Column(
                            modifier = Modifier.padding(
                                horizontal = if (isPureEdition) 11.dp else 12.dp,
                                vertical = if (isPureEdition) 8.dp else 8.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(if (isPureEdition) 6.dp else 8.dp),
                            content = { descriptionContent() },
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.detailsReveal(RevealGroup.Description),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { descriptionContent() }
                }
                if (!content?.tags.isNullOrEmpty()) {
                    DetailsTagChips(
                        // Keep the mapped list stable so the tag chips skip while the rest of the page loads.
                        // Sets are equal in any order, but the chips follow the order, so compare as a list.
                        tags = remember(content?.tags?.toList()) {
                            content?.tags.orEmpty().map { tag ->
                                DetailsTagChip(tag, tag.title, highlighted = isSensitiveDetailsTag(tag))
                            }
                        },
                        onTagClick = onTagClick,
                        modifier = Modifier.padding(top = 4.dp).detailsReveal(RevealGroup.Tags),
                        outlined = effectiveShowSummaryCards,
                    )
                }
            }
        }


    }
}

@Composable
private fun DetailsMetaItem.asMetadataEntry(@DrawableRes iconRes: Int): DetailsMetadataEntry =
    DetailsMetadataEntry(
        label = label,
        value = value,
        icon = rememberSafePainter(iconRes),
        valueMuted = valueMuted,
        onClick = onClick,
        navigationIcon = if (onClick != null) rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight) else null,
        modifier = if (onClick == null) {
            Modifier.semantics(mergeDescendants = true) {}
        } else {
            Modifier.clip(RoundedCornerShape(8.dp)).semantics { role = Role.Button }
        },
    )

internal val DetailsSummaryGlassRole = GlassComponentRole.ContentOverlay

private val DetailsSummaryGlassShapes = mutableMapOf<Dp, CachedGlassShape>()

internal fun summaryCardGlassShape(cornerRadius: Dp): CachedGlassShape =
    DetailsSummaryGlassShapes.getOrPut(cornerRadius) { CachedGlassShape(RoundedRectangle(cornerRadius)) }

internal fun summaryCardBackdrop(base: Backdrop): Backdrop =
    object : Backdrop by base {
        override val effectInputScale: Float
            get() = chapterPanelEffectInputScale(BackdropQuality.inputScale)
        override val prefersAutoCompositing: Boolean
            get() = true
    }

@Composable
private fun DetailsSummaryCard(
    panoramaEnabled: Boolean,
    baseBackdrop: Backdrop?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val cornerRadius = LocalInterfaceStyleTokens.current.groupCornerRadius.coerceAtMost(18.dp)
    if (baseBackdrop != null) {
        val cardBackdrop = remember(baseBackdrop) { summaryCardBackdrop(baseBackdrop) }
        GlassSurface(
            modifier = modifier,
            style = GlassDefaults.subtleStyle(),
            shape = summaryCardGlassShape(cornerRadius),
            componentRole = DetailsSummaryGlassRole,
            highlightOnIdle = false,
            pressFeedbackEnabled = false,
            backdropOverride = cardBackdrop,
            content = { content() },
        )
    } else {
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(cornerRadius),
            color = colors.surfaceContainer.copy(alpha = if (panoramaEnabled) 0.88f else 1f),
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.34f)),
            content = content,
        )
    }
}

/**
 * Compact tonal rating & comments pill placed right beside the Favorite button,
 * matching [DetailsHeaderIconButton] and [ReadingStatusChip] height, corner radius, and Monet
 * tonal styling. Tapping opens the draggable [DetailsRatingAndCommentsSheet].
 */
@Composable
private fun DetailsCompactRatingCommentsButton(
    ratingText: String?,
    discussionCount: Int,
    hasUserRating: Boolean,
    buttonHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val expressive = LocalMaterialExpressiveComponentsEnabled.current
    val shape = RoundedCornerShape(if (expressive) 20.dp else 16.dp)
    val containerColor = if (hasUserRating) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.detailsButtonContainerColor()
    }
    val contentColor = if (hasUserRating) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier.height(buttonHeight),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = if (hasUserRating) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
        },
        tonalElevation = if (hasUserRating) 2.dp else 0.dp,
        shadowElevation = if (hasUserRating) 2.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .tvFocusable(shape = shape, addFocusTarget = false)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = rememberSafePainter(R.drawable.ic_star_small),
                contentDescription = null,
                tint = if (hasUserRating) contentColor else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
            )
            if (!ratingText.isNullOrBlank()) Text(
                text = ratingText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painter = rememberSafePainter(R.drawable.ic_comment),
                contentDescription = stringResource(R.string.pure_details_rating_sheet_title),
                modifier = Modifier.size(14.dp),
                tint = contentColor,
            )
            if (ratingText.isNullOrBlank() && discussionCount > 0) {
                Text(discussionCount.toString(), style = MaterialTheme.typography.labelMedium, color = contentColor)
            }
        }
    }
}

@Composable
private fun DetailsSummaryProgress(progress: Float) {
    if (progress <= 0f) return

    val displayedProgress = ReadingProgress.normalizeCompleted(progress)
    val wholePercent = ReadingProgress.percentToString(displayedProgress)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LinearProgressIndicator(
            progress = { displayedProgress },
            modifier = Modifier.weight(1f).height(3.dp),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Text(
            text = if (wholePercent == "0") {
                stringResource(R.string.details_progress_below_one_percent)
            } else {
                "$wholePercent%"
            },
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

/**
 * Compact inline switch between the description and the supplemental metadata view.
 *
 * Deliberately not a [androidx.compose.material3.SingleChoiceSegmentedButtonRow]: the
 * Material3 segmented row is a full-width ~40dp band, which dominated this card and read
 * as a separate section rather than as a view switch for the text below it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsViewToggle(
    isSupplementalMetadataSelected: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    wrapLabels: Boolean = false,
) {
    val options = listOf(
        false to stringResource(R.string.description),
        true to stringResource(R.string.details_additional_metadata),
    )
    val shape = if (wrapLabels) RoundedCornerShape(16.dp) else RoundedCornerShape(percent = 50)
    val containerModifier = modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .padding(2.dp)
    val choices: @Composable () -> Unit = {
        options.forEach { (value, label) ->
            val selected = isSupplementalMetadataSelected == value
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = if (wrapLabels) 2 else 1,
                overflow = if (wrapLabels) TextOverflow.Ellipsis else TextOverflow.Clip,
                modifier = Modifier
                    .clip(shape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.surface
                        } else {
                            Color.Transparent
                        },
                    )
                    .tvFocusable(shape = shape, addFocusTarget = false)
                    .clickable(role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
    if (wrapLabels) {
        FlowRow(
            modifier = containerModifier,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { choices() }
    } else {
        Row(modifier = containerModifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) { choices() }
    }
}

@Composable
private fun SupplementalMetadataDescription(
    properties: List<Pair<String, String>>,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    SelectionContainer(
        // 同上：补充信息也是一整块可选文本，遥控器上不该为它多留一个看不见的停靠点。
        modifier = Modifier.focusProperties { if (isTvPresentation) canFocus = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            properties.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(96.dp),
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
