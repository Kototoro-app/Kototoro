package org.skepsun.kototoro.details.ui.compose

import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.community.ui.formatCommunityScore
import org.skepsun.kototoro.community.ui.CommunityRatingViewModel
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import org.skepsun.kototoro.core.ui.compose.DetailsSectionDivider
import android.os.Build
import android.util.Log
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import org.skepsun.kototoro.migration.data.FavouriteTitle
import org.skepsun.kototoro.migration.ui.duplicate.duplicateSourceTitle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.ImageRequest
import org.skepsun.kototoro.R
import org.skepsun.kototoro.community.domain.CommunityExternalRef
import org.skepsun.kototoro.community.domain.CommunityExternalService
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.appUrl
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.compose.CompactTopBarItemSpacing
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.KototoroPullToRefreshBox
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.sharedCoverMemoryCacheKey
import org.skepsun.kototoro.core.nav.PendingDetailsNavigation
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.util.ReversibleActionObserver
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeFeatherExtension
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver
import org.skepsun.kototoro.core.util.ext.isHttpUrl
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.ReadingSearchSectionUiState
import org.skepsun.kototoro.details.ui.model.ChapterListItem
import org.skepsun.kototoro.details.ui.model.ContentBranch
import org.skepsun.kototoro.details.ui.model.DetailsSourceOption
import org.skepsun.kototoro.details.ui.model.DetailsSupplementAction
import org.skepsun.kototoro.details.ui.model.HistoryInfo
import org.skepsun.kototoro.details.ui.model.resolveVideoDetailsPlayback
import org.skepsun.kototoro.core.ui.chapters.VideoEpisodePreviewItem
import org.skepsun.kototoro.core.ui.chapters.VideoEpisodePreviewSection
import org.skepsun.kototoro.core.ui.chapters.VideoLineOption
import org.skepsun.kototoro.core.ui.chapters.stripEpisodeLinePrefix
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStyle
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStylePolicy
import org.skepsun.kototoro.core.ui.compose.detailsMediaStylePolicy
import org.skepsun.kototoro.details.ui.compose.pane.DetailsPaneHost
import org.skepsun.kototoro.details.ui.compose.state.CompactDetailsPaneAnchor
import org.skepsun.kototoro.details.ui.compose.state.rememberDetailsPaneState
import org.skepsun.kototoro.details.ui.model.EntityRelationSection
import org.skepsun.kototoro.details.ui.model.EntityRelationItem
import org.skepsun.kototoro.details.ui.pager.bookmarks.BookmarksViewModel
import org.skepsun.kototoro.details.ui.pager.pages.PagesViewModel
import org.skepsun.kototoro.download.ui.dialog.DownloadDialogViewModel
import org.skepsun.kototoro.download.ui.compose.DownloadDialog
import org.skepsun.kototoro.download.ui.worker.DownloadStartedObserver
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.ui.SpaceSwitcherIcon
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.favourites.ui.categories.select.compose.FavoriteCategoryDialog
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface
import org.skepsun.kototoro.stats.ui.sheet.ContentStatsViewModel
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect

@Composable
internal fun DetailsScrollableContent(
    mangaDetails: org.skepsun.kototoro.details.data.ContentDetails?,
    localSize: Long,
    historyInfo: HistoryInfo,
    videoPlaybackCardColor: androidx.compose.ui.graphics.Color,
    favouriteCategories: Set<org.skepsun.kototoro.core.model.FavouriteCategory>,
    linkedTrackingItems: List<org.skepsun.kototoro.details.ui.model.LinkedTrackingItemUiModel>,
    readingStatus: ScrobblingStatus,
    unifiedRating: Float,
    canEditUnifiedRating: Boolean,
    trackingSuggestion: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult?,
    metadataSourceOptions: List<DetailsSourceOption>,
    readingSourceOptions: List<DetailsSourceOption>,
    relatedContent: List<ContentListModel>,
    supplementalMetadataProperties: List<Pair<String, String>>,
    supplementalSections: List<EntityRelationSection>,
    supplementalActions: List<DetailsSupplementAction>,
    supplementalCommentThreads: List<org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItemDetails.CommentThread> = emptyList(),
    supplementalCommentsUrl: String? = null,
    supplementalReviews: List<org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItemDetails.ReviewEntry> = emptyList(),
    supplementalReviewsUrl: String? = null,
    trackerCommentCount: Int = 0,
    trackerReviewCount: Int = 0,
    showUnboundTrackingAutoMatch: Boolean = false,
    unboundMatchEnabledSources: List<org.skepsun.kototoro.core.model.ContentSourceInfo> = emptyList(),
    unboundMatchSearchSections: List<ReadingSearchSectionUiState> = emptyList(),
    unboundMatchIsLoading: Boolean = false,
    unboundMatchHasSearched: Boolean = false,
    onSelectAutoMatchedSource: (Content) -> Unit = {},
    onRetryAutoMatch: () -> Unit = {},
    resolvedContentType: ContentType?,
    resolvedMetadataLanguage: String?,
    resolvedReadingLanguage: String?,
    entityRelationSections: List<EntityRelationSection>,
    translatedTitle: String?,
    translatedDescription: String?,
    isShowingTranslation: Boolean,
    panoramaEnabled: Boolean,
    showSummaryCards: Boolean,
    summaryCardBackdrop: Backdrop?,
    settings: org.skepsun.kototoro.core.prefs.AppSettings,
    collapseProgressProvider: () -> Float,
    coverVisualAlphaProvider: () -> Float,
    coverUrl: String?,
    fallbackCoverUrl: String?,
    content: org.skepsun.kototoro.parsers.model.Content?,
    isTemporaryReadOnly: Boolean,
    isWorkDetails: Boolean,
    savedElsewhere: FavouriteTitle? = null,
    onOpenFavourite: (Long) -> Unit = {},
    /** Inline source-health warning (message + Migrate), null when the source is fine. */
    sourceHealthNotice: String? = null,
    onMigrateSource: () -> Unit = {},
    /** "Don't show again" for the warning; null when this warning cannot be silenced. */
    onDisableSourceNotice: (() -> Unit)? = null,
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    outerHorizontalPadding: Dp = AppLayoutTokens.screenHorizontalPadding,
    headerTopSpacing: androidx.compose.ui.unit.Dp = 0.dp,
    bottomSpacerHeight: androidx.compose.ui.unit.Dp,
    preferLightweightFirstFrame: Boolean = false,
    pendingTagSearch: (ContentTag) -> Unit,
    pendingAuthorSearch: (String, ContentSource) -> Unit,
    onInfoCardBoundsSync: (Float, Float) -> Unit,
    onFavoriteClick: () -> Unit,
    onFavoriteLongClick: (() -> Unit)? = null,
    onSupplementalRelationClick: (EntityRelationItem) -> Unit,
    onOpenMetadataSourceSheet: () -> Unit,
    onOpenReadingSourceSheet: () -> Unit,
    onUpdateLinkedTrackingStatus: (org.skepsun.kototoro.details.ui.model.LinkedTrackingItemUiModel, ScrobblingStatus) -> Unit,
    onUpdateReadingStatus: (ScrobblingStatus) -> Unit,
    onUpdateUnifiedRating: (Float) -> Unit,
    onUpdateTrackerRating: (Float, Set<ScrobblerService>) -> Unit = { _, _ -> },
    onEntityClick: (EntityRelationItem) -> Unit,
    onActionClick: (DetailsAction) -> Unit,
    sharedElementKey: String? = null,
    isWideAdaptiveLayout: Boolean = false,
    mediaStylePolicy: DetailsMediaStylePolicy = detailsMediaStylePolicy(resolvedContentType?.name),
    chapters: List<ChapterListItem> = emptyList(),
    branches: List<ContentBranch> = emptyList(),
    selectedBranch: String? = null,
    isChaptersReversed: Boolean = false,
    onSelectBranch: (String?) -> Unit = {},
    onToggleChaptersReversed: () -> Unit = {},
    onOpenChapter: (Long) -> Unit = {},
    onPlayFromFirstClick: () -> Unit = {},
) {
    val context = LocalContext.current
    val isWorkActionEnabled = isWorkDetails && !isTemporaryReadOnly
    val source = content?.source
    val visibleSupplementalSections = remember(preferLightweightFirstFrame, supplementalSections, entityRelationSections) {
        if (preferLightweightFirstFrame) {
            return@remember emptyList()
        }
        val hasEntityCharacterSection = entityRelationSections.any { it.titleRes == R.string.entity_graph_section_characters }
        if (hasEntityCharacterSection) {
            supplementalSections.filterNot { it.titleRes == R.string.entity_graph_section_characters }
        } else {
            supplementalSections
        }
    }
    Column(
        modifier = modifier
            .padding(contentPadding)
            .verticalScroll(scrollState),
    ) {
        if (headerTopSpacing > 0.dp) {
            Spacer(modifier = Modifier.height(headerTopSpacing))
        }
        if (isTemporaryReadOnly || !isWorkDetails) {
            TemporaryDetailsReadOnlyNotice(
                modifier = Modifier
                    .fillMaxWidth()
                    .detailsReveal(RevealGroup.Metadata)
                    .padding(horizontal = outerHorizontalPadding, vertical = 8.dp),
            )
        }
        if (savedElsewhere != null) {
            OtherSourceFavouriteNotice(
                source = org.skepsun.kototoro.core.model.ContentSource(savedElsewhere.source),
                onClick = { onOpenFavourite(savedElsewhere.id) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = outerHorizontalPadding, vertical = 4.dp),
            )
        }
        if (sourceHealthNotice != null) {
            DetailsSourceHealthNotice(
                message = sourceHealthNotice,
                onMigrate = onMigrateSource,
                onDisable = onDisableSourceNotice,
                modifier = Modifier
                    .fillMaxWidth()
                    .detailsReveal(RevealGroup.Metadata)
                    .padding(horizontal = outerHorizontalPadding, vertical = 8.dp),
            )
        }
        val playback = remember(mangaDetails, selectedBranch, historyInfo, mediaStylePolicy, panoramaEnabled) {
            if (mediaStylePolicy.useCenteredHeroHeader && panoramaEnabled && !historyInfo.isChapterMissing) {
                resolveVideoDetailsPlayback(
                    mangaDetails?.allChapters.orEmpty(), selectedBranch, historyInfo.history,
                )
            } else {
                null
            }
        }
        val communityContent = remember(mangaDetails) { mangaDetails?.toContent() }
        val communityTrackerRefs = remember(linkedTrackingItems) {
            linkedTrackingItems.mapNotNull { item ->
                CommunityExternalService.of(item.service.name)?.let { CommunityExternalRef(it, item.remoteId) }
            }
        }
        // One instance for the meta strip's score and the rating section further down.
        val communityViewModel = hiltViewModel<CommunityRatingViewModel>(
            key = "community-rating-${communityContent?.id ?: 0L}",
        )
        LaunchedEffect(communityContent, communityTrackerRefs) {
            communityContent?.let { communityViewModel.bind(it, communityTrackerRefs) }
        }
        val communityState = communityViewModel.state.collectAsStateWithLifecycle().value
        val sourceScore = remember(communityContent?.hasRating, communityContent?.rating) {
            communityContent?.takeIf { it.hasRating }
                ?.let { String.format(java.util.Locale.getDefault(), "%.1f", it.rating * 10f) }
        }
        val ratingBringIntoView = remember { BringIntoViewRequester() }
        val ratingScope = rememberCoroutineScope()
        val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
        var showPureRatingCommentsSheet by rememberSaveable(communityContent?.id ?: content?.id) {
            mutableStateOf(false)
        }
        DetailsHeader(
            mangaDetails = mangaDetails,
            localSize = localSize,
            favouriteCategories = favouriteCategories,
            historyInfo = historyInfo,
            linkedTrackingItems = linkedTrackingItems,
            readingStatus = readingStatus,
            unifiedRating = unifiedRating,
            canEditUnifiedRating = canEditUnifiedRating,
            trackingSuggestion = trackingSuggestion,
            metadataSourceOptions = metadataSourceOptions,
            readingSourceOptions = readingSourceOptions,
            supplementalMetadataProperties = supplementalMetadataProperties,
            supplementalActions = supplementalActions,
            resolvedContentType = resolvedContentType,
            metadataLanguageCode = resolvedMetadataLanguage,
            readingLanguageCode = resolvedReadingLanguage,
            translatedTitle = translatedTitle,
            translatedDescription = translatedDescription,
            isShowingTranslation = isShowingTranslation,
            panoramaEnabled = panoramaEnabled,
            showSummaryCards = showSummaryCards,
            summaryCardBackdrop = summaryCardBackdrop,
            settings = settings,
            collapseProgressProvider = collapseProgressProvider,
            coverVisualAlphaProvider = coverVisualAlphaProvider,
            coverUrl = coverUrl,
            fallbackCoverUrl = fallbackCoverUrl,
            sharedElementKey = sharedElementKey,
            showWorkActions = isWorkActionEnabled,
            isWideAdaptiveLayout = isWideAdaptiveLayout,
            mediaStylePolicy = mediaStylePolicy,
            videoPlayback = playback,
            videoPlaybackCardColor = videoPlaybackCardColor,
            canPlayVideo = isWorkActionEnabled && (chapters.isNotEmpty() || historyInfo.totalChapters > 0),
            canPlayFromFirst = isWorkActionEnabled && chapters.isNotEmpty(),
            canPlayIncognito = !historyInfo.isIncognitoMode,
            onPlayClick = { onActionClick(DetailsAction.Resume) },
            onPlayFromFirstClick = onPlayFromFirstClick,
            onPlayIncognitoClick = { onActionClick(DetailsAction.ResumeIncognito) },
            outerHorizontalPadding = outerHorizontalPadding,

            onInfoCardBoundsSync = onInfoCardBoundsSync,
            onCoverClick = { onActionClick(DetailsAction.OpenCover) },
            onFavoriteClick = onFavoriteClick,
            onFavoriteLongClick = onFavoriteLongClick,
            onSourceClick = { onActionClick(DetailsAction.OpenSource(it)) },
            onTrackingSourceClick = { option ->
                option.trackingService?.let { service ->
                    onActionClick(DetailsAction.OpenTrackingDiscover(service, forceLoad = true))
                }
            },
            onOpenTrackingDiscover = { service ->
                onActionClick(DetailsAction.OpenTrackingDiscover(service))
            },
            onOpenMetadataSourceSheet = {
                if (!isTemporaryReadOnly) onOpenMetadataSourceSheet()
            },
            onOpenReadingSourceSheet = {
                if (isWorkActionEnabled) onOpenReadingSourceSheet()
            },
            onOpenChapters = {
                if (isWorkActionEnabled) onActionClick(DetailsAction.ToggleList)
            },
            onOpenSupplementalAction = { action ->
                onActionClick(DetailsAction.OpenWebUrl(action.url))
            },
            onAuthorClick = { author ->
                source?.let { currentSource ->
                    pendingAuthorSearch(author, currentSource)
                }
            },
            onTagClick = pendingTagSearch,
            onOpenLinkedTracking = { linked ->
                onActionClick(DetailsAction.OpenTrackingDetails(linked.service, linked.remoteId, linked.url))
            },
            onManageLinkedTracking = { linked ->
                onActionClick(DetailsAction.ManageTrackingBinding(linked.service, linked.remoteId, linked.title, linked.url))
            },
            onUpdateLinkedTrackingStatus = onUpdateLinkedTrackingStatus,
            onUpdateReadingStatus = onUpdateReadingStatus,
            onUpdateUnifiedRating = onUpdateUnifiedRating,
            metaRatingValue = communityState?.rating?.let { formatCommunityScore(it.mean) } ?: sourceScore,
            onMetaRatingClick = when {
                isPureEdition -> { { showPureRatingCommentsSheet = true } }
                communityContent != null && !preferLightweightFirstFrame -> {
                    { ratingScope.launch { ratingBringIntoView.bringIntoView() } }
                }
                else -> null
            },
            trackerCommentCount = trackerCommentCount,
            trackerReviewCount = trackerReviewCount,
            onOpenRatingAndCommentsSheet = if (isPureEdition) {
                { showPureRatingCommentsSheet = true }
            } else {
                null
            },
            onRemoveLinkedTracking = { match -> onActionClick(DetailsAction.RemoveTrackingMatch(match)) },
            onBindTrackingSuggestion = { match -> onActionClick(DetailsAction.BindTrackingMatch(match)) },
            onOpenTrackingSuggestion = { match ->
                onActionClick(DetailsAction.OpenTrackingDetails(match.service, match.remoteId, match.url))
            },
            onIgnoreTrackingSuggestion = { match, scope -> onActionClick(DetailsAction.IgnoreTrackingSuggestion(scope, match)) },
            onManageTrackingSuggestion = { match ->
                onActionClick(DetailsAction.ManageTrackingBinding(match.service, match.remoteId, match.title, match.url, showSuggestions = true))
            },
        )
        // This unbounded column can span many viewports. Apply opacity to
        // the separate sections without rasterizing one tall intermediate layer.
        Column(Modifier.detailsReveal(RevealGroup.Tags, modulateAlpha = true)) {
            DetailsLowerPartHost(DetailsPart.Rating) {
                if (!preferLightweightFirstFrame &&
                    mediaStylePolicy.useInlineEpisodePreview &&
                    !isWideAdaptiveLayout &&
                    isWorkActionEnabled &&
                    (chapters.isNotEmpty() || historyInfo.totalChapters > 0)
                ) {
                    val defaultLineLabel = stringResource(R.string.system_default)
                    val previewItems = remember(chapters, selectedBranch, context) {
                        chapters.map { item ->
                            VideoEpisodePreviewItem(
                                id = item.chapter.id,
                                title = stripEpisodeLinePrefix(item.getTitle(context.resources), selectedBranch),
                                subtitle = item.description,
                                isCurrent = item.isCurrent,
                                isWatched = item.isDimmed && !item.isCurrent,
                            )
                        }
                    }
                    val lineOptions = remember(branches, defaultLineLabel) {
                        branches.map { branch ->
                            VideoLineOption(
                                branch = branch.name,
                                label = branch.name ?: defaultLineLabel,
                                isSelected = branch.isSelected,
                            )
                        }
                    }
                    DetailsSectionDivider(
                        horizontalPadding = outerHorizontalPadding,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    VideoEpisodePreviewSection(
                        episodes = previewItems,
                        totalCount = chapters.size.coerceAtLeast(historyInfo.totalChapters),
                        lines = lineOptions,
                        isReversed = isChaptersReversed,
                        onSelectLine = onSelectBranch,
                        onToggleReverse = onToggleChaptersReversed,
                        onShowAllClick = { onActionClick(DetailsAction.ToggleList) },
                        onEpisodeClick = { episode -> onOpenChapter(episode.id) },
                        modifier = Modifier.padding(horizontal = outerHorizontalPadding, vertical = 12.dp),
                    )
                }
                if (!preferLightweightFirstFrame &&
                    mediaStylePolicy.style == DetailsMediaStyle.NOVEL &&
                    !isWideAdaptiveLayout &&
                    isWorkActionEnabled &&
                    chapters.isNotEmpty()
                ) {
                    NovelCatalogSummary(
                        chapters = chapters,
                        totalCount = chapters.size.coerceAtLeast(historyInfo.totalChapters),
                        isReversed = isChaptersReversed,
                        horizontalPadding = outerHorizontalPadding,
                        onShowAll = { onActionClick(DetailsAction.ToggleList) },
                    )
                }
                if (!preferLightweightFirstFrame && isPureEdition && showUnboundTrackingAutoMatch) {
                    val targetTitles = remember(translatedTitle, content?.title, content?.altTitles, mangaDetails?.searchTitle) {
                        buildList {
                            translatedTitle?.takeIf { it.isNotBlank() }?.let(::add)
                            content?.title?.takeIf { it.isNotBlank() }?.let(::add)
                            mangaDetails?.searchTitle?.takeIf { it.isNotBlank() }?.let(::add)
                            content?.altTitles.orEmpty().filter { it.isNotBlank() }.forEach(::add)
                        }.distinct()
                    }
                    PureTrackingAutoMatchSection(
                        targetTitles = targetTitles,
                        enabledSources = unboundMatchEnabledSources,
                        searchSections = unboundMatchSearchSections,
                        isLoading = unboundMatchIsLoading,
                        hasSearched = unboundMatchHasSearched,
                        outerHorizontalPadding = outerHorizontalPadding,
                        onSelectMatch = onSelectAutoMatchedSource,
                        onRetryMatch = onRetryAutoMatch,
                        onManualSearch = onOpenReadingSourceSheet,
                    )
                }
                if (!preferLightweightFirstFrame && !isPureEdition && communityContent != null) {
                    DetailsRatingHost(
                        content = communityContent,
                        community = communityState,
                        communityViewModel = communityViewModel,
                        trackerRefs = communityTrackerRefs,
                        sourceScore = sourceScore,
                        linkedTrackingItems = linkedTrackingItems,
                        trackerRating = unifiedRating,
                        onUpdateTrackerRating = onUpdateTrackerRating,
                        horizontalPadding = outerHorizontalPadding,
                        onSearchTitle = { title -> onActionClick(DetailsAction.SearchTitleEverywhere(title)) },
                        onOpenContent = { content -> onActionClick(DetailsAction.OpenContent(content)) },
                        trackerCommentCount = trackerCommentCount,
                        trackerReviewCount = trackerReviewCount,
                        onOpenTrackerComments = { onActionClick(DetailsAction.ShowTrackerComments) },
                        onOpenTrackerReviews = { onActionClick(DetailsAction.ShowTrackerReviews) },
                        modifier = Modifier.bringIntoViewRequester(ratingBringIntoView),
                    )
                }
                if (isPureEdition && showPureRatingCommentsSheet) {
                    DetailsRatingAndCommentsSheet(
                        content = communityContent ?: content,
                        community = communityState,
                        communityViewModel = communityViewModel,
                        trackerRefs = communityTrackerRefs,
                        sourceScore = sourceScore,
                        linkedTrackingItems = linkedTrackingItems,
                        trackerRating = unifiedRating,
                        onUpdateTrackerRating = onUpdateTrackerRating,
                        onSearchTitle = { title -> onActionClick(DetailsAction.SearchTitleEverywhere(title)) },
                        onOpenContent = { target ->
                            showPureRatingCommentsSheet = false
                            onActionClick(DetailsAction.OpenContent(target))
                        },
                        commentThreads = supplementalCommentThreads,
                        commentsExternalUrl = supplementalCommentsUrl,
                        reviews = supplementalReviews,
                        reviewsExternalUrl = supplementalReviewsUrl,
                        onDismissRequest = { showPureRatingCommentsSheet = false },
                        onOpenExternal = { url ->
                            showPureRatingCommentsSheet = false
                            onActionClick(DetailsAction.OpenWebUrl(url))
                        },
                    )
                }
            }
            DetailsLowerPartHost(DetailsPart.Related) {
                if (!preferLightweightFirstFrame && relatedContent.isNotEmpty()) {
                    DetailsRelatedContentSection(
                        items = relatedContent,
                        outerHorizontalPadding = outerHorizontalPadding,
                        onItemClick = { item ->
                            onActionClick(DetailsAction.OpenContent(item.toContentWithOverride()))
                        },
                    )
                }
                if (visibleSupplementalSections.isNotEmpty()) {
                    DetailsRelationSections(
                        sections = visibleSupplementalSections,
                        outerHorizontalPadding = outerHorizontalPadding,
                        onItemClick = { item ->
                            val service = item.trackingService
                            val remoteId = item.remoteId
                            when {
                                item.type != null -> {
                                    onEntityClick(item)
                                }
                                service != null && remoteId != null -> {
                                    onActionClick(DetailsAction.OpenTrackingDetails(service, remoteId, item.url))
                                }
                                shouldOpenTrackingRelationSheet(item) -> {
                                    onSupplementalRelationClick(item)
                                }
                                !item.url.isNullOrBlank() -> {
                                    onSupplementalRelationClick(item)
                                }
                            }
                        },
                    )
                }
                if (!preferLightweightFirstFrame && entityRelationSections.isNotEmpty()) {
                    DetailsRelationSections(
                        sections = entityRelationSections,
                        outerHorizontalPadding = outerHorizontalPadding,
                        onItemClick = { item ->
                            val service = item.trackingService
                            val remoteId = item.remoteId
                            when {
                                item.type != null -> {
                                    onEntityClick(item)
                                }
                                service != null && remoteId != null -> {
                                    onActionClick(DetailsAction.OpenTrackingDetails(service, remoteId, item.url))
                                }
                                !item.url.isNullOrBlank() -> {
                                    onSupplementalRelationClick(item)
                                }
                            }
                        },
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(bottomSpacerHeight))
    }
}

@Composable
private fun OtherSourceFavouriteNotice(source: ContentSource, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_heart), contentDescription = null, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.details_possible_favourite), style = MaterialTheme.typography.labelMedium)
                Text(
                    text = duplicateSourceTitle(source),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun TemporaryDetailsReadOnlyNotice(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = stringResource(R.string.details_temporary_read_only_notice),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

internal fun shouldOpenTrackingRelationSheet(item: EntityRelationItem): Boolean {
    return item.trackingService == null &&
        item.remoteId == null &&
        !item.url.isNullOrBlank() &&
        (!item.subtitle.isNullOrBlank() || !item.supportingText.isNullOrBlank() || item.detailLines.isNotEmpty())
}
