package org.skepsun.kototoro.details.ui.compose




import org.skepsun.kototoro.core.ui.adaptive.rememberAndroidTabletLayoutClass
import org.skepsun.kototoro.core.ui.adaptive.TabletDetailsPanes
import org.skepsun.kototoro.core.ui.adaptive.TabletLayoutClass
import org.skepsun.kototoro.core.ui.compose.DetailsMediaStyle
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.derivedStateOf
import android.os.Build
import android.widget.Toast
import android.util.Log
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxScope
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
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
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.skepsun.kototoro.migration.data.FavouriteTitle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.ImageRequest
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.appUrl
import org.skepsun.kototoro.core.model.getLocalizedTitle
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.AppLayoutTokens
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.CompactTopBarItemSpacing
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.TabletUiMode
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.compose.KototoroPullToRefreshBox
import org.skepsun.kototoro.core.ui.compose.KototoroSnackbarHost
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.ProvideComposeRipple
import org.skepsun.kototoro.core.ui.compose.sharedCoverMemoryCacheKey
import org.skepsun.kototoro.core.nav.PendingDetailsNavigation
import org.skepsun.kototoro.core.ui.compose.rememberSafePainter
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.util.ReversibleActionObserver
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeGradient
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeFeatherExtension
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlurTintScale
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.currentGlassSurfaceRoute
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.CoverDominantColor
import org.skepsun.kototoro.core.ui.theme.LocalAmoledTheme
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.ui.compose.detailsMediaStylePolicy
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.util.ext.findActivity
import org.skepsun.kototoro.reader.ui.ReaderNavigationCallback
import org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver
import org.skepsun.kototoro.core.exceptions.UnsupportedSourceException
import org.skepsun.kototoro.details.domain.DetailsSourceNoticeKind
import org.skepsun.kototoro.details.domain.detailsOwnsSourceError
import org.skepsun.kototoro.details.domain.detailsSourceNoticeIsDismissible
import org.skepsun.kototoro.details.domain.detailsSourceNoticeKind
import org.skepsun.kototoro.core.util.ext.isHttpUrl
import org.skepsun.kototoro.core.util.ext.mangaExtra
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.core.util.ext.takeIfUsableImageUri
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.model.DetailsSourceOption
import org.skepsun.kototoro.details.ui.model.DetailsSupplementAction
import org.skepsun.kototoro.details.ui.model.HistoryInfo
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
import org.skepsun.kototoro.tracker.domain.canAutoDownloadNovelUpdates
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.ui.SpaceSwitcherIcon
import org.skepsun.kototoro.reader.ui.PageSaveHelper
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.favourites.ui.categories.select.compose.FavoriteCategoryDialog
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface
import org.skepsun.kototoro.stats.ui.sheet.ContentStatsViewModel
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun Color.withDetailsMinAlpha(minAlpha: Float): Color {
    return copy(alpha = alpha.coerceAtLeast(minAlpha))
}

internal fun Color.detailsPanelContainerColor(): Color = withDetailsMinAlpha(0.70f)

@Composable
internal fun rememberDetailsBottomBarGlassPrefs() =
    rememberGlassPrefsOrFallback()

private val DetailsTopChromeShadowElevation = 6.dp
private val ModernDetailsDockHeight = 86.dp
private val ModernDetailsDockBottomClearance = 16.dp
internal val DetailsDockContentHorizontalPadding = 8.dp
internal val ModernDetailsDockCompactPrimaryWidth = 112.dp
internal val ModernDetailsDockToolsWidth = 92.dp
internal val ModernDetailsDockTabButtonWidth = 42.dp
internal val ModernDetailsDockTabSpacing = 2.dp
private val DualPaneDetailsReadDockMinWidth = 146.dp
internal val DualPaneDetailsDockGap = 6.dp
internal val DualPaneDetailsPrimaryDockMinWidth =
    DualPaneDetailsReadDockMinWidth + DualPaneDetailsDockGap + ModernDetailsDockToolsWidth
internal val ModernDetailsDockMoreButtonWidth = 40.dp
internal val ModernDetailsDockChromeHeight = 52.dp
internal val GridSizeControlsHeight = 84.dp
internal val ModernDetailsDockExpandedPanelGap = 12.dp
internal const val ModernDetailsDockAnimationDurationMillis = 380
internal const val PageThumbnailAspectRatioMin = 0.35f
internal const val PageThumbnailAspectRatioMax = 1f
internal const val PageThumbnailHeightRatioMin = 1f
internal const val PageThumbnailHeightRatioMax = 1f / PageThumbnailAspectRatioMin

@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun DetailsScreen(
    viewModel: DetailsViewModel,
    pagesViewModel: PagesViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settings: AppSettings,
    appRouter: AppRouter,
    pageSaveHelper: PageSaveHelper,
    onBackClick: () -> Unit,
    activeSpaceId: SpaceId? = null,
    onSpaceSwitcherClick: () -> Unit = {},
    onBottomPanelStateChanged: (Float, Dp) -> Unit = { _, _ -> },
    sharedElementKey: String? = null,
    onActionClick: (DetailsAction) -> Unit = {},
    isTemporaryReadOnly: Boolean = false,
) {
    val editionPolicy = LocalUiEditionPolicy.current
    val baseColorScheme = MaterialTheme.colorScheme
    val isDarkTheme = if (editionPolicy.useCoverAdaptiveAccent) {
        baseColorScheme.isDarkTheme()
    } else {
        isSystemInDarkTheme()
    }
    val isAmoledTheme = LocalAmoledTheme.current
    val isCoverAdaptiveTintEnabled by settings.observeAsState(AppSettings.KEY_PURE_COVER_ADAPTIVE_TINT) {
        isPureCoverAdaptiveTintEnabled
    }
    val reducedVisualEffects by settings.observeAsState(AppSettings.KEY_REDUCED_VISUAL_EFFECTS) {
        isReducedVisualEffectsEnabled
    }
    val detailsPrimaryUiState by viewModel.detailsPrimaryUiState.collectAsStateWithLifecycle()
    val currentCoverOptions by viewModel.detailsCoverOptions.collectAsStateWithLifecycle()
    val mangaDetails = detailsPrimaryUiState.mangaDetails
    val initialContent = remember { PendingDetailsNavigation.lastContent() }
    val content = mangaDetails?.toContent() ?: initialContent
    val chosenCover = currentCoverOptions?.takeIf { it.workId == mangaDetails?.id }?.selectedImage
    val rootCoverUrl = chosenCover?.primary
        ?: mangaDetails?.coverUrl?.takeIfUsableImageUri()
        ?: content?.largeCoverUrl?.takeIfUsableImageUri()
        ?: chosenCover?.fallback
        ?: content?.coverUrl?.takeIfUsableImageUri()
    val dominantCoverColor = rememberCoverDominantColor(
        content = content,
        coverUrl = rootCoverUrl,
    )
    val targetColorScheme = remember(
        baseColorScheme,
        dominantCoverColor,
        editionPolicy.useCoverAdaptiveAccent,
        isCoverAdaptiveTintEnabled,
        isDarkTheme,
        isAmoledTheme,
    ) {
        resolveDetailsCoverColorScheme(
            baseColorScheme = baseColorScheme,
            dominantCoverColor = dominantCoverColor,
            useCoverAdaptiveAccent = editionPolicy.useCoverAdaptiveAccent,
            isCoverAdaptiveTintEnabled = isCoverAdaptiveTintEnabled,
            isDarkTheme = isDarkTheme,
            isAmoledTheme = isAmoledTheme,
        )
    }
    val activeColorScheme = rememberAnimatedDetailsColorScheme(
        target = targetColorScheme,
        animate = resolveDetailsColorSchemeAnimationEnabled(
            useCoverAdaptiveAccent = editionPolicy.useCoverAdaptiveAccent,
            isPureEdition = editionPolicy.isPureEdition,
            reducedVisualEffects = reducedVisualEffects,
        ),
    )
    val contentBlock: @Composable () -> Unit = {
        DetailsScreenContent(
            viewModel = viewModel,
            pagesViewModel = pagesViewModel,
            bookmarksViewModel = bookmarksViewModel,
            settings = settings,
            appRouter = appRouter,
            pageSaveHelper = pageSaveHelper,
            onBackClick = onBackClick,
            activeSpaceId = activeSpaceId,
            onSpaceSwitcherClick = onSpaceSwitcherClick,
            onBottomPanelStateChanged = onBottomPanelStateChanged,
            sharedElementKey = sharedElementKey,
            onActionClick = onActionClick,
            isTemporaryReadOnly = isTemporaryReadOnly,
            precomputedDominantCoverColor = dominantCoverColor,
            precomputedCoverUrl = rootCoverUrl,
            isCoverAdaptiveTintEnabled = isCoverAdaptiveTintEnabled,
        )
    }
    if (editionPolicy.useCoverAdaptiveAccent) {
        MaterialExpressiveTheme(
            colorScheme = activeColorScheme,
            motionScheme = remember { MotionScheme.expressive() },
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography,
            content = { ProvideComposeRipple(contentBlock) },
        )
    } else {
        MaterialTheme(
            colorScheme = targetColorScheme,
            content = { ProvideComposeRipple(contentBlock) },
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun DetailsScreenContent(
    viewModel: DetailsViewModel,
    pagesViewModel: PagesViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settings: AppSettings,
    appRouter: AppRouter,
    pageSaveHelper: PageSaveHelper,
    onBackClick: () -> Unit,
    activeSpaceId: SpaceId? = null,
    onSpaceSwitcherClick: () -> Unit = {},
    onBottomPanelStateChanged: (Float, Dp) -> Unit = { _, _ -> },
    sharedElementKey: String? = null,
    onActionClick: (DetailsAction) -> Unit = {},
    isTemporaryReadOnly: Boolean = false,
    precomputedDominantCoverColor: Color? = null,
    precomputedCoverUrl: String? = null,
    isCoverAdaptiveTintEnabled: Boolean = true,
) {
    val detailsScreenState = rememberDetailsScreenState()
    val showDeleteLocalDialog by detailsScreenState.showDeleteLocalDialog
    val showShareOptions by detailsScreenState.showShareOptions
    val pendingAuthorSearch by detailsScreenState.pendingAuthorSearch
    val pendingTagSearch by detailsScreenState.pendingTagSearch
    val showFavoriteDialog by detailsScreenState.showFavoriteDialog
    val showDownloadDialog by detailsScreenState.showDownloadDialog
    val showReadingRecordSheet by detailsScreenState.showReadingRecordSheet
    val showCommentsDialog by detailsScreenState.showCommentsDialog
    val showReviewsDialog by detailsScreenState.showReviewsDialog
    val selectedSupplementalRelationItem by detailsScreenState.selectedSupplementalRelationItem
    val showMetadataSourceDialog by detailsScreenState.showMetadataSourceDialog
    val showReadingSourceDialog by detailsScreenState.showReadingSourceDialog
    val isModernDockCompact by detailsScreenState.isModernDockCompact
    val toolbarBottomPx by detailsScreenState.toolbarBottomPx
    val lastToolbarBottomPx by detailsScreenState.lastToolbarBottomPx
    val infoCardTopPx by detailsScreenState.infoCardTopPx
    val infoCardMidPx by detailsScreenState.infoCardMidPx
    val initialInfoCardTopPx by detailsScreenState.initialInfoCardTopPx
    val initialInfoCardMidPx by detailsScreenState.initialInfoCardMidPx
    val interfaceStyleTokens = LocalInterfaceStyleTokens.current
    var showSuggestionResults by rememberSaveable { mutableStateOf(false) }
    var trackingPanelServiceId by rememberSaveable { mutableStateOf<Int?>(null) }
    val trackingEditBusy by viewModel.trackingEditBusy.collectAsStateWithLifecycle()
    val detailsPrimaryUiState by viewModel.detailsPrimaryUiState.collectAsStateWithLifecycle()
    val localSize by viewModel.localSize.collectAsStateWithLifecycle()
    val readingRecordSnapshot by viewModel.readingRecordSnapshot.collectAsStateWithLifecycle()
    val translationUiState by viewModel.translationUiState.collectAsStateWithLifecycle()
    val chaptersPaneControlsUiState by viewModel.chaptersPaneControlsUiState.collectAsStateWithLifecycle()
    val pagesGridScale by pagesViewModel.gridScale.collectAsStateWithLifecycle(initialValue = settings.gridSizePages / 100f)
    val pageThumbnailAspectRatio by settings.observeAsState(AppSettings.KEY_PAGE_THUMBNAIL_ASPECT_RATIO) {
        pageThumbnailAspectRatio
    }
    val sourceBindingUiState by viewModel.sourceBindingUiState.collectAsStateWithLifecycle()
    val detailsSupplementUiState by viewModel.detailsSupplementUiState.collectAsStateWithLifecycle()
    val metadataSearchUiState by viewModel.metadataSearchUiState.collectAsStateWithLifecycle()
    val readingSearchUiState by viewModel.readingSearchUiState.collectAsStateWithLifecycle()
    val mangaDetails = detailsPrimaryUiState.mangaDetails
    val currentCoverOptions by viewModel.detailsCoverOptions.collectAsStateWithLifecycle()
    val coverOptions = currentCoverOptions?.takeIf { it.workId == mangaDetails?.id }
    var coverChooserWorkId by rememberSaveable { mutableStateOf<Long?>(null) }
    val remoteContent = detailsPrimaryUiState.remoteContent
    val favouriteCategories = detailsPrimaryUiState.favouriteCategories
    val historyInfo = detailsPrimaryUiState.historyInfo
    val branches = detailsPrimaryUiState.branches
    val isStatsAvailable = detailsPrimaryUiState.isStatsAvailable
    val relatedContent = detailsPrimaryUiState.relatedContent
    val trackingSuggestion = detailsPrimaryUiState.trackingSuggestion
    val linkedTrackingItems = detailsPrimaryUiState.linkedTrackingItems
    val readingStatus = detailsPrimaryUiState.readingStatus
    val unifiedRating = detailsPrimaryUiState.unifiedRating
    val canEditUnifiedRating = detailsPrimaryUiState.canEditUnifiedRating
    val isLoading = detailsPrimaryUiState.isLoading
    val entityRelationSections = detailsPrimaryUiState.entityRelationSections
    val activeLocalBrowserContent = detailsPrimaryUiState.activeLocalBrowserContent
    val isWorkDetails = detailsPrimaryUiState.isWorkDetails
    val isWorkActionEnabled = isWorkDetails && !isTemporaryReadOnly
    val isChaptersReversed = chaptersPaneControlsUiState.isChaptersReversed
    val isChaptersInGridView = chaptersPaneControlsUiState.isChaptersInGridView
    val isHideReadChapters = chaptersPaneControlsUiState.isHideReadChapters
    val isKeepReadChaptersDimmed = chaptersPaneControlsUiState.isKeepReadChaptersDimmed
    val isMergeRepeatedChapters = chaptersPaneControlsUiState.isMergeRepeatedChapters
    val showMergeRepeatedChapters = chaptersPaneControlsUiState.showMergeRepeatedChapters
    val isDownloadedOnly = chaptersPaneControlsUiState.isDownloadedOnly
    val chapterEmptyReason = chaptersPaneControlsUiState.emptyReason
    val metadataSourceOptions = sourceBindingUiState.metadataSourceOptions
    val readingSourceOptions = sourceBindingUiState.readingSourceOptions
    val metadataChapterTabs = sourceBindingUiState.metadataChapterTabs
    val readingChapterTabs = sourceBindingUiState.readingChapterTabs
    val resolvedMetadataContentType = sourceBindingUiState.resolvedMetadataContentType
    val resolvedMetadataLanguage = sourceBindingUiState.resolvedMetadataLanguage
    val resolvedReadingLanguage = sourceBindingUiState.resolvedReadingLanguage
    val translatedTitle = translationUiState.translatedTitle
    val translatedDescription = translationUiState.translatedDescription
    val isShowingTranslation = translationUiState.isShowingTranslation
    val hasTranslationCache = translationUiState.hasTranslationCache
    val isTranslating = translationUiState.isTranslating
    val showTranslateAction = translationUiState.showTranslateAction
    val supplementalMetadataProperties = detailsSupplementUiState.metadataProperties
    val supplementalSections = detailsSupplementUiState.sections
    val supplementalActions = detailsSupplementUiState.actions
    val supplementalCommentThreads = detailsSupplementUiState.commentThreads
    val supplementalCommentsUrl = detailsSupplementUiState.commentsUrl
    val supplementalReviews = detailsSupplementUiState.reviews
    val supplementalReviewsUrl = detailsSupplementUiState.reviewsUrl
    val metadataSearchServices = metadataSearchUiState.services
    val authorizedTrackingServices = metadataSearchUiState.authorizedServices
    val selectedMetadataSearchService = metadataSearchUiState.selectedService
    val metadataSearchQuery = metadataSearchUiState.query
    val metadataSearchResults = metadataSearchUiState.results
    val metadataSearchSections = metadataSearchUiState.sections
    val metadataSearchLoading = metadataSearchUiState.isLoading
    val metadataSearchHasSearched = metadataSearchUiState.hasSearched
    val metadataSearchError = metadataSearchUiState.errorMessage
    val languagePresets by viewModel.languagePresets.collectAsStateWithLifecycle()
    val activeLanguagePresetId by viewModel.activeLanguagePresetId.collectAsStateWithLifecycle()
    val globalTagBlacklistCount by viewModel.globalTagBlacklistCount.collectAsStateWithLifecycle()
    val readingSearchSources = readingSearchUiState.sources
    val readingSearchQuery = readingSearchUiState.query
    val readingSearchSections = readingSearchUiState.sections
    val readingSearchLoading = readingSearchUiState.isLoading
    val readingSearchHasSearched = readingSearchUiState.hasSearched
    val readingSearchState = readingSearchUiState.state
    val readingSearchScopeFilterUiState = readingSearchUiState.scopeFilterUiState

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val rootView = LocalView.current
    val panoramaPrefs = rememberPanoramaBackdropPrefs(settings)
    val downloadDialogViewModel: DownloadDialogViewModel = hiltViewModel()
    val initialContent = remember { PendingDetailsNavigation.lastContent() }
    val content = mangaDetails?.toContent() ?: initialContent
    val autoDownloadNovel = mangaDetails?.local?.manga?.takeIf { it.canAutoDownloadNovelUpdates() }
        ?: content?.takeIf { it.canAutoDownloadNovelUpdates() }
    val novelAutoDownloadPolicies by viewModel.novelAutoDownloadPolicies.collectAsStateWithLifecycle()
    val contentType = resolvedMetadataContentType
    val mediaStylePolicy = remember(contentType) { detailsMediaStylePolicy(contentType?.name) }
    val chapters by viewModel.chapters.collectAsStateWithLifecycle(initialValue = emptyList())
    val selectedBranch by viewModel.selectedBranch.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(
        content?.id,
        content?.source?.name,
        content?.source?.locale,
        metadataSourceOptions,
        readingSourceOptions,
        resolvedMetadataLanguage,
        resolvedReadingLanguage,
    ) {
        Log.i(
            "DetailsTrace",
            "ui.state contentId=${content?.id} contentSource=${content?.source?.name} " +
                "contentLocale=${content?.source?.locale} metadata=${metadataSourceOptions.map { "${it.key}:${it.source?.name}:${it.source?.locale}:${it.isSelected}" }} " +
                "reading=${readingSourceOptions.map { "${it.key}:${it.source?.name}:${it.source?.locale}:${it.isSelected}" }} " +
                "metadataLanguage=$resolvedMetadataLanguage readingLanguage=$resolvedReadingLanguage",
        )
    }
    val selectedMetadataOption = metadataSourceOptions.firstOrNull { it.isSelected }
        ?: metadataSourceOptions.firstOrNull()
    val metadataBrowserTarget = remember(selectedMetadataOption, content) {
        selectedMetadataOption?.url
            ?.takeIf { it.isHttpUrl() }
            ?.let { url ->
                BrowserTarget(
                    url = url,
                    source = selectedMetadataOption.source,
                    title = selectedMetadataOption.title ?: content?.title,
                )
            }
            ?: content
                ?.takeIf { selectedMetadataOption?.trackingService == null && it.publicUrl.isHttpUrl() }
                ?.let { localContent ->
                    BrowserTarget(
                        url = localContent.publicUrl,
                        source = localContent.source,
                        title = localContent.title,
                    )
                }
    }
    val localBrowserTarget = remember(activeLocalBrowserContent, metadataBrowserTarget) {
        activeLocalBrowserContent?.takeIf { it.publicUrl.isHttpUrl() }?.takeUnless { local ->
            local.publicUrl == metadataBrowserTarget?.url &&
                local.source == metadataBrowserTarget.source
        }?.let { local ->
            BrowserTarget(
                url = local.publicUrl,
                source = local.source,
                title = local.title,
            )
        }
    }
    val chooseReadingSource: (() -> Unit)? = if (isWorkActionEnabled) {
        { detailsScreenState.setShowReadingSourceDialog(true) }
    } else {
        null
    }
    val readingSourceLabelRes = remember(contentType) {
        when (contentType) {
            ContentType.VIDEO,
            ContentType.HENTAI_VIDEO -> R.string.details_playback_source
            else -> R.string.details_reading_source
        }
    }
    val isShortcutSupported = remember(context) { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }
    val configuration = LocalConfiguration.current
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val scrollState = rememberScrollState()
    val landscapeLeftScrollState = rememberScrollState()
    LaunchedEffect(activeSpaceId) {
        viewModel.setSpaceContext(activeSpaceId)
    }
    val editionPolicy = LocalUiEditionPolicy.current
    val isUnboundTracking = remember(isWorkDetails, isTemporaryReadOnly, content?.source?.name, readingSourceOptions) {
        isUnboundTrackingWork(
            isWorkDetails = isWorkDetails,
            isTemporaryReadOnly = isTemporaryReadOnly,
            contentSourceName = content?.source?.name,
            readingSourceOptions = readingSourceOptions,
        )
    }
    var autoMatchedTrackingKey by rememberSaveable { mutableStateOf<String?>(null) }
    val unboundTrackingKey = remember(editionPolicy.isPureEdition, isUnboundTracking, content?.source?.name, content?.id, content?.title) {
        if (editionPolicy.isPureEdition && isUnboundTracking && !content?.title.isNullOrBlank()) {
            "${content.source.name}:${content.id}:${content.title}"
        } else {
            null
        }
    }
    LaunchedEffect(unboundTrackingKey, readingSearchHasSearched, readingSearchLoading) {
        if (unboundTrackingKey != null &&
            autoMatchedTrackingKey != unboundTrackingKey &&
            !readingSearchHasSearched &&
            !readingSearchLoading
        ) {
            autoMatchedTrackingKey = unboundTrackingKey
            viewModel.searchReadingBindings()
        }
    }
    LaunchedEffect(showReadingSourceDialog, isWorkDetails) {
        if (showReadingSourceDialog && isWorkDetails && !readingSearchHasSearched && !readingSearchLoading) {
            viewModel.searchReadingBindings()
        }
    }
    val availableTabIds = remember(contentType, settings.isPagesTabEnabled) {
        resolveAvailableDetailsTabIds(contentType, settings)
    }
    // Android and Windows share the expanded-window decision; Android supplies its tablet-mode preference.
    // Relaxed tablet detection also splits medium windows (600dp+, e.g. foldable inner screens, #630);
    // strict detection keeps portrait tablets single-column until the window is expanded.
    val tabletLayoutClass = rememberAndroidTabletLayoutClass(settings)
    val tabletUiMode by settings.observeAsState(AppSettings.KEY_TABLET_UI_MODE) { tabletUiMode }
    val isWideAdaptiveLayout = isTvPresentation || when (tabletLayoutClass) {
        TabletLayoutClass.EXPANDED -> true
        TabletLayoutClass.MEDIUM -> tabletUiMode == TabletUiMode.RELAXED
        TabletLayoutClass.COMPACT -> false
    }
    val isModernDetailsDockEnabled by settings.observeAsState(AppSettings.KEY_MODERN_DETAILS_DOCK) {
        isModernDetailsDockEnabled
    }
    val density = LocalDensity.current
    val navigationBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val compactPaneCollapsedHeight = remember(navigationBarBottomPadding, isModernDetailsDockEnabled) {
        if (isModernDetailsDockEnabled) {
            (ModernDetailsDockHeight + navigationBarBottomPadding + ModernDetailsDockBottomClearance)
                .coerceIn(112.dp, 160.dp)
        } else {
            (96.dp + navigationBarBottomPadding).coerceIn(104.dp, 160.dp)
        }
    }
    val detailsPaneState = rememberDetailsPaneState(
        screenHeightDp = configuration.screenHeightDp,
        collapsedHeight = compactPaneCollapsedHeight,
        initialPageGridSizeValue = settings.gridSizePages.toFloat(),
        initialPageThumbnailAspectRatio = settings.pageThumbnailAspectRatio,
        initialSelectedTabId = settings.defaultDetailsTab,
        initialChapterQuery = "",
    )
    // Kept with the page, because folding the device or returning from the reader can rebuild the side pane.
    var isSidePaneEntered by rememberSaveable { mutableStateOf(false) }
    val compactPaneHeight = detailsPaneState.paneHeight
    val compactPaneAnchor = detailsPaneState.anchor
    val pageGridSizeValue = detailsPaneState.pageGridSizeValue
    val pageThumbnailAspectRatioValue = detailsPaneState.pageThumbnailAspectRatio
    val isPageThumbnailsFitPreview by settings.observeAsState(AppSettings.KEY_PAGE_THUMBNAILS_FIT_PREVIEW) {
        isPageThumbnailsFitPreview
    }
    val sheetTabSelection = remember(detailsPaneState.selectedTabId, availableTabIds) {
        detailsPaneState.resolvedSelectedTabId(availableTabIds)
    }
    val modernDockCollapseThresholdPx = with(density) { 32.dp.roundToPx() }
    val modernDockExpandThresholdPx = with(density) { 16.dp.roundToPx() }
    LaunchedEffect(
        isModernDetailsDockEnabled,
        isWideAdaptiveLayout,
        compactPaneAnchor,
        scrollState,
        modernDockCollapseThresholdPx,
        modernDockExpandThresholdPx,
    ) {
        if (!isModernDetailsDockEnabled || isWideAdaptiveLayout || compactPaneAnchor != CompactDetailsPaneAnchor.Collapsed) {
            detailsScreenState.setIsModernDockCompact(false)
            return@LaunchedEffect
        }
        var lastScrollValue = scrollState.value
        var accumulatedScroll = 0
        snapshotFlow { scrollState.value }.collect { currentScrollValue ->
            val delta = currentScrollValue - lastScrollValue
            lastScrollValue = currentScrollValue
            if (delta == 0) return@collect

            accumulatedScroll = when {
                delta > 0 && accumulatedScroll < 0 -> delta
                delta < 0 && accumulatedScroll > 0 -> delta
                else -> accumulatedScroll + delta
            }
            when {
                accumulatedScroll >= modernDockCollapseThresholdPx -> {
                    detailsScreenState.setIsModernDockCompact(true)
                    accumulatedScroll = 0
                }
                accumulatedScroll <= -modernDockExpandThresholdPx -> {
                    detailsScreenState.setIsModernDockCompact(false)
                    accumulatedScroll = 0
                }
            }
        }
    }
    LaunchedEffect(isWideAdaptiveLayout, detailsPaneState.chapterSelectionState) {
        if (!isWideAdaptiveLayout && detailsPaneState.chapterSelectionState != null) {
            detailsPaneState.onChapterSelectionActivated()
        }
    }
    LaunchedEffect(pagesGridScale) {
        detailsPaneState.syncPageGridSizeValue((pagesGridScale * 100f).coerceIn(50f, 150f))
    }
    LaunchedEffect(pageThumbnailAspectRatio) {
        detailsPaneState.syncPageThumbnailAspectRatio(
            pageThumbnailAspectRatio.coerceIn(PageThumbnailAspectRatioMin, PageThumbnailAspectRatioMax),
        )
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val duplicateViewModel: org.skepsun.kototoro.migration.ui.duplicate.DuplicateFavouriteViewModel = hiltViewModel()
    val duplicateResult by duplicateViewModel.duplicates.collectAsStateWithLifecycle()
    var pendingDuplicateCheck by remember { mutableStateOf(false) }
    var skipDuplicateSheet by remember { mutableStateOf(false) }
    // A plain tap on the heart saves into the default category when one is set; a long press always asks.
    var saveToDefaultCategory by remember { mutableStateOf(false) }
    val favouriteScope = rememberCoroutineScope()
    val startFavouriteFlow: (Boolean) -> Unit = { useDefault ->
        val current = content
        if (current != null && favouriteCategories.isEmpty()) {
            skipDuplicateSheet = false
            saveToDefaultCategory = useDefault
            pendingDuplicateCheck = true
            duplicateViewModel.check(current)
        } else {
            detailsScreenState.setShowFavoriteDialog(true)
        }
    }
    val sourceHealth by duplicateViewModel.health.collectAsStateWithLifecycle()
    val isFavourite = favouriteCategories.isNotEmpty()
    val previewContent = content?.takeIf { isWorkActionEnabled && !isFavourite }
    var savedElsewhere by remember(previewContent?.id, previewContent?.source?.name) {
        mutableStateOf<FavouriteTitle?>(null)
    }
    LaunchedEffect(lifecycleOwner, previewContent?.id, previewContent?.source?.name,
        previewContent?.title, previewContent?.altTitles) {
        val current = previewContent ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            savedElsewhere = duplicateViewModel.preview(current)
        }
    }
    LaunchedEffect(content?.id, isFavourite) {
        val current = content ?: return@LaunchedEffect
        if (isFavourite) duplicateViewModel.loadHealth(current)
    }
    val healthKind = when (sourceHealth) {
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.UNINSTALLED -> DetailsSourceNoticeKind.UNINSTALLED
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.BROKEN -> DetailsSourceNoticeKind.BROKEN
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.FAILING -> DetailsSourceNoticeKind.FAILING
        // A disabled or merely suspicious source still works; the entry being open proves it, so no migrate prompt.
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.SUSPICIOUS,
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.DISABLED,
        org.skepsun.kototoro.migration.domain.SourceHealthStatus.HEALTHY -> DetailsSourceNoticeKind.NONE
    }
    // A load that failed because the source cannot serve content is the same news as the health
    // warning, so it feeds the inline notice instead of a snackbar pinned over the "Read" dock.
    var sourceUnavailable by remember(content?.id) { mutableStateOf(false) }
    // The same switch as the favourites banner: one "don't show again" silences both guesses.
    val sourceHealthWarningsEnabled by settings.observeAsState(AppSettings.KEY_SOURCE_HEALTH_BANNER) {
        isSourceHealthBannerEnabled
    }
    val noticeKind = detailsSourceNoticeKind(
        healthKind = healthKind,
        sourceUnavailable = sourceUnavailable,
        healthWarningsEnabled = sourceHealthWarningsEnabled,
    )
    val onDisableSourceNotice: (() -> Unit)? = if (detailsSourceNoticeIsDismissible(noticeKind)) {
        { settings.isSourceHealthBannerEnabled = false }
    } else {
        null
    }
    val noticeLabel = when (noticeKind) {
        DetailsSourceNoticeKind.UNINSTALLED -> stringResource(R.string.migration_health_uninstalled)
        DetailsSourceNoticeKind.BROKEN -> stringResource(R.string.migration_health_broken)
        DetailsSourceNoticeKind.FAILING -> stringResource(R.string.migration_health_failing)
        DetailsSourceNoticeKind.NONE -> null
    }
    val noticeMessage = noticeLabel?.let { stringResource(R.string.migration_health_details_warning, it) }
    val onMigrateSource: () -> Unit = {
        content?.let { appRouter.openMigration(longArrayOf(it.id)) }
        Unit
    }
    val toolbarGapPx = with(density) { 12.dp.toPx() }

    LaunchedEffect(availableTabIds) {
        detailsPaneState.syncSelectedTabs(
            availableTabIds = availableTabIds,
            defaultTabId = settings.defaultDetailsTab,
            onDefaultResolved = { resolvedDefaultTab ->
                settings.defaultDetailsTab = resolvedDefaultTab
            },
        )
    }

    LaunchedEffect(isWideAdaptiveLayout) {
        if (isWideAdaptiveLayout) {
            landscapeLeftScrollState.scrollTo(0)
        }
    }
    DisposableEffect(lifecycleOwner, rootView, viewModel) {
        val errorObserver = SnackbarErrorObserver(rootView)
        // The inline notice above already says the source is unusable, so the "this source is not
        // supported" snackbar it triggers would be the same sentence twice -- and a floating one.
        viewModel.onError.observeEvent(
            lifecycleOwner,
            object : kotlinx.coroutines.flow.FlowCollector<Throwable> {
                override suspend fun emit(value: Throwable) {
                    val isUnsupportedSource = value is UnsupportedSourceException
                    if (isUnsupportedSource) {
                        sourceUnavailable = true
                    }
                    if (!detailsOwnsSourceError(isUnsupportedSource)) {
                        errorObserver.emit(value)
                    }
                }
            },
        )
        viewModel.onActionDone.observeEvent(lifecycleOwner, ReversibleActionObserver(rootView))
        viewModel.onDownloadStarted.observeEvent(lifecycleOwner, DownloadStartedObserver(rootView))
        viewModel.onShowMessage.observeEvent(lifecycleOwner) { messageResId ->
            Toast.makeText(rootView.context, messageResId, Toast.LENGTH_LONG).show()
        }
        val sourceBindingsObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSourceBindings()
                viewModel.refreshLocalChapters()
            }
        }
        lifecycleOwner.lifecycle.addObserver(sourceBindingsObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(sourceBindingsObserver)
        }
    }
    val compactCollapseProgressProvider = remember(
        scrollState,
        landscapeLeftScrollState,
        toolbarGapPx,
        isWideAdaptiveLayout,
    ) {
        {
            calculateDetailsScrollProgress(
                scrollValue = scrollState.value,
                landscapeScrollValue = landscapeLeftScrollState.value,
                toolbarBottomPx = toolbarBottomPx,
                infoCardTopPx = infoCardTopPx,
                initialInfoCardTopPx = initialInfoCardTopPx,
                toolbarGapPx = toolbarGapPx,
                isWideAdaptiveLayout = isWideAdaptiveLayout,
                disableInWideLayout = true,
            )
        }
    }
    val toolbarTitleProgressProvider = remember(
        scrollState,
        landscapeLeftScrollState,
        toolbarGapPx,
        isWideAdaptiveLayout,
    ) {
        {
            calculateDetailsScrollProgress(
                scrollValue = scrollState.value,
                landscapeScrollValue = landscapeLeftScrollState.value,
                toolbarBottomPx = toolbarBottomPx,
                infoCardTopPx = infoCardTopPx,
                initialInfoCardTopPx = initialInfoCardTopPx,
                toolbarGapPx = toolbarGapPx,
                isWideAdaptiveLayout = isWideAdaptiveLayout,
                disableInWideLayout = false,
            )
        }
    }
    val syncInfoCardBounds: (Float, Float) -> Unit = remember {
        { top, bottom ->
            val midpoint = (top + bottom) / 2f
            detailsScreenState.setInfoCardTopPx(top)
            detailsScreenState.setInfoCardMidPx(midpoint)
            if (top.isFinite() && (!initialInfoCardTopPx.isFinite() || top > initialInfoCardTopPx)) {
                detailsScreenState.setInitialInfoCardTopPx(top)
                detailsScreenState.setInitialInfoCardMidPx(midpoint)
            }
        }
    }
    val compactSheetExpansionProgressProvider = remember(detailsPaneState) {
        { detailsPaneState.expansionProgress }
    }
    val reportedBottomPanelExpansion = if (compactPaneAnchor == CompactDetailsPaneAnchor.Collapsed) 0f else 1f
    val currentBottomPanelStateChanged by rememberUpdatedState(onBottomPanelStateChanged)
    LaunchedEffect(reportedBottomPanelExpansion, compactPaneCollapsedHeight, isWideAdaptiveLayout) {
        currentBottomPanelStateChanged(
            if (isWideAdaptiveLayout) 0f else reportedBottomPanelExpansion,
            if (isWideAdaptiveLayout) 0.dp else compactPaneCollapsedHeight,
        )
    }
    DisposableEffect(Unit) {
        onDispose { currentBottomPanelStateChanged(0f, 0.dp) }
    }
    val edgeProgress = remember(scrollState, isWideAdaptiveLayout, detailsPaneState) {
        {
            val scrollFraction = scrollState.value.toFloat() / scrollState.maxValue.coerceAtLeast(1)
            val exposedFraction = if (isWideAdaptiveLayout) 1f else 1f - detailsPaneState.expansionProgress
            (scrollFraction * exposedFraction).coerceIn(0f, 1f)
        }
    }
    val edgeVisible by remember(edgeProgress) { derivedStateOf { edgeProgress() > 0.01f } }
    val toolbarTitle = translatedTitle ?: content?.title.orEmpty()
    val isCompactPaneFullyExpanded = !isWideAdaptiveLayout && compactPaneAnchor == CompactDetailsPaneAnchor.Full
    val visibleStatusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val statusBarTopPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val fallbackStatusBarTopPadding = remember(context, density) {
        val statusBarHeightResId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (statusBarHeightResId > 0) {
            with(density) { context.resources.getDimensionPixelSize(statusBarHeightResId).toDp() }
        } else {
            40.dp
        }
    }
    var stableStatusBarTopPadding by remember {
        mutableStateOf(statusBarTopPadding.takeIf { it > 0.dp } ?: fallbackStatusBarTopPadding)
    }
    LaunchedEffect(isWideAdaptiveLayout, statusBarTopPadding) {
        if (isWideAdaptiveLayout) {
            stableStatusBarTopPadding = 0.dp
        } else if (statusBarTopPadding > stableStatusBarTopPadding) {
            stableStatusBarTopPadding = statusBarTopPadding
        }
    }
    val overlayTopBarInset = remember(
        isWideAdaptiveLayout,
        stableStatusBarTopPadding,
        interfaceStyleTokens.mainTopBarHeight,
    ) {
        if (isWideAdaptiveLayout) {
            0.dp
        } else {
            // Keep the content start position stable when returning from fullscreen surfaces that briefly report zero insets.
            stableStatusBarTopPadding + interfaceStyleTokens.mainTopBarHeight + 8.dp
        }
    }
    val panoramaExtraHeightDp = panoramaPrefs.extraHeight.coerceAtLeast(0).dp
    val compactPanoramaTopBarInset = remember(
        stableStatusBarTopPadding,
        interfaceStyleTokens.mainTopBarHeight,
    ) {
        stableStatusBarTopPadding + interfaceStyleTokens.mainTopBarHeight
    }
    val detailsHeaderTopSpacing = if (panoramaPrefs.isEnabled) {
        if (mediaStylePolicy.useVideoHeroBackdrop) {
            compactPanoramaTopBarInset
        } else {
            compactPanoramaTopBarInset + panoramaExtraHeightDp
        }
    } else {
        overlayTopBarInset
    }
    val landscapeHeaderTopSpacing = if (panoramaPrefs.isEnabled && !mediaStylePolicy.useVideoHeroBackdrop) {
        panoramaExtraHeightDp
    } else {
        0.dp
    }
    // DetailsScrollableContent already fades as a cached offscreen layer with (1f - expansion);
    // mutating a child cover alpha per frame would both double-fade the cover and invalidate that
    // screen-sized offscreen cache on every animation frame.
    val headerCoverVisualAlphaProvider = remember { { 1f } }

    val clearChapterSearch: () -> Unit = remember(detailsPaneState, viewModel) {
        {
            detailsPaneState.clearChapterQuery {
                viewModel.performChapterSearch(null)
            }
        }
    }
    val chosenCover = coverOptions?.selectedImage
    val normalizedPrimaryCoverUrl = chosenCover?.primary ?: mangaDetails?.coverUrl?.takeIfUsableImageUri()
    val normalizedFallbackCoverUrl = if (chosenCover != null) {
        chosenCover.fallback
    } else {
        content?.coverUrl?.takeIfUsableImageUri()
    }
    val headerCoverUrl = normalizedPrimaryCoverUrl ?: normalizedFallbackCoverUrl
    var hasPanoramaLoadFailed by remember(normalizedPrimaryCoverUrl) { mutableStateOf(false) }
    val currentPanoramaCoverUrl = if (hasPanoramaLoadFailed && normalizedFallbackCoverUrl != null) {
        normalizedFallbackCoverUrl
    } else {
        normalizedPrimaryCoverUrl
            ?: content?.largeCoverUrl?.takeIfUsableImageUri()
            ?: normalizedFallbackCoverUrl
    }
    val handleBackPress = remember(isWideAdaptiveLayout, compactPaneAnchor, detailsPaneState, clearChapterSearch, onBackClick) {
        {
            if (isWideAdaptiveLayout) {
                onBackClick()
            } else {
                detailsPaneState.handleBack(
                    onBackClick = onBackClick,
                    onChapterSearchClosed = clearChapterSearch,
                )
            }
        }
    }

    val shouldInterceptPaneBack = !isWideAdaptiveLayout && detailsPaneState.shouldHandleBack
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        PredictiveBackHandler(enabled = shouldInterceptPaneBack) { progress ->
            try {
                progress.collect { }
                handleBackPress()
            } catch (_: CancellationException) {
                Unit
            }
        }
    } else {
        BackHandler(enabled = shouldInterceptPaneBack) {
            handleBackPress()
        }
    }

    LaunchedEffect(sheetTabSelection, isCompactPaneFullyExpanded) {
        detailsPaneState.syncChapterSearchContext(
            selectedTabId = sheetTabSelection,
            chaptersTabId = DETAILS_TAB_CHAPTERS,
            isSheetFullyExpanded = isCompactPaneFullyExpanded,
            onClosed = clearChapterSearch,
        )
    }

    val updateChapterQuery: (String) -> Unit = remember(detailsPaneState, viewModel) {
        { query ->
            detailsPaneState.updateChapterQuery(query) { searchQuery ->
                viewModel.performChapterSearch(searchQuery)
            }
        }
    }
    val updatePageGridSize: (Float) -> Unit = remember(detailsPaneState, settings) {
        { value ->
            detailsPaneState.updatePageGridSizeValue(value) { updatedValue ->
                settings.gridSizePages = updatedValue.toInt()
            }
        }
    }
    val chapterGridSizeValue by settings.observeAsState(AppSettings.KEY_GRID_SIZE_CHAPTERS) {
        gridSizeChapters.toFloat()
    }
    val updateChapterGridSize: (Float) -> Unit = remember(settings) {
        { value -> settings.gridSizeChapters = value.toInt() }
    }
    val updatePageThumbnailAspectRatio: (Float) -> Unit = remember(detailsPaneState, settings) {
        { value ->
            detailsPaneState.updatePageThumbnailAspectRatio(value) { updatedValue ->
                settings.pageThumbnailAspectRatio = updatedValue
            }
        }
    }
    val togglePageThumbnailsFitPreview: () -> Unit = remember(settings, isPageThumbnailsFitPreview) {
        {
            settings.isPageThumbnailsFitPreview = !isPageThumbnailsFitPreview
        }
    }
    val toggleChapterSearch: () -> Unit = remember(detailsPaneState, clearChapterSearch) {
        {
            detailsPaneState.toggleChapterSearch(onClosed = clearChapterSearch)
        }
    }
    val persistSelectedPaneTab: (Int) -> Unit = remember(detailsPaneState, availableTabIds, settings) {
        { requestedTabId ->
            detailsPaneState.selectTab(
                requestedTabId = requestedTabId,
                availableTabIds = availableTabIds,
                onPersist = { resolvedTab ->
                    settings.lastDetailsTab = resolvedTab
                },
            )
        }
    }

    val openPaneTab: (Int) -> Unit = remember(
        isWideAdaptiveLayout,
        compactPaneAnchor,
        sheetTabSelection,
        isModernDetailsDockEnabled,
        persistSelectedPaneTab,
    ) {
        { requestedTabId ->
            val shouldCollapseModernPane = isModernDetailsDockEnabled &&
                !isWideAdaptiveLayout &&
                compactPaneAnchor != CompactDetailsPaneAnchor.Collapsed &&
                requestedTabId == sheetTabSelection
            if (isModernDetailsDockEnabled) {
                detailsScreenState.setIsModernDockCompact(false)
            }
            persistSelectedPaneTab(requestedTabId)
            if (!isWideAdaptiveLayout) {
                if (shouldCollapseModernPane) {
                    detailsPaneState.animateTo(CompactDetailsPaneAnchor.Collapsed)
                } else {
                    detailsPaneState.onOpenPaneRequested()
                }
            }
        }
    }
    val handleActionClick: (DetailsAction) -> Unit = handleDetailsAction@{ action ->
        if (!isWorkActionEnabled && action.isWorkOnlyAction()) {
            return@handleDetailsAction
        }
        when (action) {
            is DetailsAction.ManageTrackingBinding -> {
                if (action.showSuggestions) {
                    viewModel.updateMetadataSearchQuery(content?.title.orEmpty())
                    viewModel.setMetadataSearchService(action.service)
                }
                showSuggestionResults = action.showSuggestions
                trackingPanelServiceId = action.service.id
                detailsScreenState.setShowMetadataSourceDialog(true)
            }
            is DetailsAction.BindTrackingMatch -> viewModel.bindTrackingMatch(action.match)
            is DetailsAction.RemoveTrackingMatch -> {
                trackingPanelServiceId = action.match.service.id
                detailsScreenState.setShowMetadataSourceDialog(true)
            }
            DetailsAction.ShowTrackerComments -> detailsScreenState.setShowCommentsDialog(true)
            DetailsAction.ShowTrackerReviews -> detailsScreenState.setShowReviewsDialog(true)
            DetailsAction.ToggleList -> {
                openPaneTab(DETAILS_TAB_CHAPTERS)
            }
            DetailsAction.ToggleGrid -> {
                openPaneTab(DETAILS_TAB_PAGES)
            }
            DetailsAction.ToggleBookmarkView -> {
                openPaneTab(DETAILS_TAB_BOOKMARKS)
            }
            DetailsAction.Download -> {
                detailsScreenState.setShowDownloadDialog(true)
            }
            DetailsAction.OpenReadingRecord -> {
                detailsScreenState.setShowReadingRecordSheet(true)
            }
            DetailsAction.OpenAlternatives -> {
                if (isWorkActionEnabled) detailsScreenState.setShowReadingSourceDialog(true)
            }
            else -> onActionClick(action)
        }
    }
    val openEntityRelationItem: (EntityRelationItem) -> Unit = { item ->
        val entityType = item.type
        val service = item.trackingService
        val remoteId = item.remoteId
        when {
            entityType != null &&
                entityType != org.skepsun.kototoro.tracking.discovery.domain.EntityType.WORK &&
                service != null &&
                remoteId != null -> {
                appRouter.openTrackingEntityDetails(
                    service = service,
                    entityType = entityType,
                    remoteId = remoteId,
                    name = item.name,
                    coverUrl = item.coverUrl,
                    url = item.url,
                )
            }
            service != null && remoteId != null -> {
                handleActionClick(DetailsAction.OpenTrackingDetails(service, remoteId, item.url))
            }
            !item.url.isNullOrBlank() -> {
                handleActionClick(DetailsAction.OpenWebUrl(item.url))
            }
        }
    }

    val openChapterById: (Long) -> Unit = remember(viewModel, context, appRouter, resolvedReadingLanguage, resolvedMetadataLanguage) {
        { chapterId ->
            val targetContent = viewModel.getContentOrNull() ?: content
            val targetChapter = targetContent?.chapters?.firstOrNull { it.id == chapterId }
                ?: chapters.firstOrNull { it.chapter.id == chapterId }?.chapter
            if (targetContent != null && targetChapter != null) {
                val navigationCallback = (context as? ReaderNavigationCallback)
                    ?: (context.findActivity() as? ReaderNavigationCallback)
                if (navigationCallback?.onChapterSelected(targetChapter) != true) {
                    val targetState = ReaderState(targetChapter.id, 0, 0)
                    viewModel.recordDetailsJump(targetState, "detail_chapter")
                    appRouter.openReader(
                        ReaderIntent.Builder(context)
                            .manga(targetContent)
                            .languages(
                                translatedLanguage = resolvedReadingLanguage,
                                sourceLanguage = resolvedMetadataLanguage,
                            )
                            .branch(viewModel.selectedBranchValue)
                            .state(targetState)
                            .build(),
                    )
                }
            }
        }
    }
    val playFromFirstEpisode: () -> Unit = remember(chapters, isChaptersReversed, openChapterById) {
        {
            val firstChapterId = if (isChaptersReversed) {
                chapters.lastOrNull()?.chapter?.id
            } else {
                chapters.firstOrNull()?.chapter?.id
            }
            if (firstChapterId != null) {
                openChapterById(firstChapterId)
            }
        }
    }

    val effectiveGlassPrefs = rememberGlassPrefsOrFallback()
    val reducedVisualEffects by settings.observeAsState(AppSettings.KEY_REDUCED_VISUAL_EFFECTS) {
        isReducedVisualEffectsEnabled
    }
    val routeLayerBackdrop = LocalLiquidGlassLayerBackdrop.current
    val reveal = rememberDetailsReveal()
    val build = rememberDetailsBuild(
        reveal = reveal,
        // A remote needs its focus target at once, and a saved scroll position needs the full height.
        mayBuildInParts = { !isTvPresentation && scrollState.value == 0 && landscapeLeftScrollState.value == 0 },
    )
    val routeTransition = LocalNavAnimatedVisibilityScope.current?.transition
    val baseDetailsSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    val desiredDominantCoverUrl = currentPanoramaCoverUrl ?: normalizedFallbackCoverUrl
    val dominantCoverColor = if (desiredDominantCoverUrl == precomputedCoverUrl) {
        precomputedDominantCoverColor
    } else {
        precomputedDominantCoverColor ?: rememberCoverDominantColor(
            content = content,
            coverUrl = desiredDominantCoverUrl,
        )
    }
    val isDetailsDark = MaterialTheme.colorScheme.isDarkTheme()
    val isAmoledTheme = LocalAmoledTheme.current
    val targetDetailsBackgroundColor = remember(
        baseDetailsSurfaceColor,
        dominantCoverColor,
        editionPolicy.useCoverAdaptiveAccent,
        isCoverAdaptiveTintEnabled,
        isDetailsDark,
        isAmoledTheme,
        reducedVisualEffects,
        mediaStylePolicy,
    ) {
        resolveDetailsPageBackgroundColor(
            baseSurfaceColor = baseDetailsSurfaceColor,
            dominantCoverColor = dominantCoverColor,
            useCoverAdaptiveAccent = editionPolicy.useCoverAdaptiveAccent,
            isCoverAdaptiveTintEnabled = isCoverAdaptiveTintEnabled,
            isDarkTheme = isDetailsDark,
            isAmoledTheme = isAmoledTheme,
            reducedVisualEffects = reducedVisualEffects,
            dominantBackgroundStrength = mediaStylePolicy.dominantBackgroundStrength,
        )
    }
    val videoPlaybackCardColor = CoverDominantColor.resolvePageBackground(
        baseColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        dominantColor = dominantCoverColor,
        isDarkTheme = isDetailsDark,
        increasedContrast = reducedVisualEffects,
        strength = 0.65f,
    )
    val detailsBackgroundColor = if (editionPolicy.isPureEdition) {
        targetDetailsBackgroundColor
    } else {
        val animated by animateColorAsState(
            targetValue = targetDetailsBackgroundColor,
            animationSpec = tween(durationMillis = 350),
            label = "detailsDominantBackgroundColor",
        )
        animated
    }
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    // The captured Box already paints the animated page color beneath the panorama.
    val detailsBackgroundBackdrop = if (!editionPolicy.disableLiquidGlassBackdrop && isIosStyle) {
        rememberLayerBackdrop()
    } else {
        null
    }
    val detailsEdgeBlurRadius = if (!editionPolicy.disableLiquidGlassBackdrop &&
        effectiveGlassPrefs.isTopImmersiveEdgeEnabled
    ) {
        immersiveEdgeBlurRadius()
    } else {
        0.dp
    }
    val captureDetailsEdge = detailsEdgeBlurRadius > 0.dp && edgeVisible
    val compactGlass = if (!isWideAdaptiveLayout && isIosStyle && effectiveGlassPrefs.isGlassEffectEnabled) {
        LocalGlassTuning.current ?: remember { emptyGlassTuningState() }
    } else null
    // The floating toolbar uses the PillControl material on every Details page, including pages without a chapter dock.
    val toolbarGlass = compactPaneAnchor != CompactDetailsPaneAnchor.Full &&
        compactGlass?.isOn(GlassTuningScope.PILL_CONTROL, GlassTuningParam.GLASS_ENABLED) == true
    val dockGlass = compactGlass.takeIf { isWorkDetails }
    val bottomBarGlass = dockGlass?.isOn(GlassTuningScope.BOTTOM_BAR, GlassTuningParam.GLASS_ENABLED) == true
    val bottomPanelGlass = dockGlass?.isOn(GlassTuningScope.BOTTOM_PANEL, GlassTuningParam.GLASS_ENABLED) == true
    val captureSummary = if (isWideAdaptiveLayout) {
        isIosStyle
    } else {
        toolbarGlass || bottomBarGlass || bottomPanelGlass || captureDetailsEdge
    }
    val showSummaryCards by settings.observeAsState(AppSettings.KEY_DETAILS_SUMMARY_CARDS) {
        isDetailsSummaryCardsEnabled
    }
    val hasPanoramaSource = currentPanoramaCoverUrl != null || sharedElementKey != null
    val summaryCardBackdrop = detailsBackgroundBackdrop.takeIf { panoramaPrefs.isEnabled && hasPanoramaSource }
    val detailsContentBackdrop = if (captureSummary) rememberLayerBackdrop() else null
    // The compact dock floats over the scrolling content, so its glass samples that content as well as the background.
    val detailsDockBackdrop = if (detailsBackgroundBackdrop != null && detailsContentBackdrop != null) {
        rememberCombinedBackdrop(detailsBackgroundBackdrop, detailsContentBackdrop)
    } else {
        detailsBackgroundBackdrop
    }
    val detailsEdgeBackgroundLayer = detailsBackgroundBackdrop ?: if (captureDetailsEdge) {
        rememberLayerBackdrop()
    } else {
        null
    }
    // The moving compact sheet sits in front of the summary. Sampling the pane host here
    // would replay its full-size refraction just to produce the narrow status-bar blur.
    val wideEdgePanesLayer = if (isWideAdaptiveLayout && captureDetailsEdge) rememberLayerBackdrop() else null
    val edgeContentLayer = if (isWideAdaptiveLayout) wideEdgePanesLayer else detailsContentBackdrop
    val detailsEdgeBackdrop = when {
        !captureDetailsEdge -> null
        !isWideAdaptiveLayout && detailsDockBackdrop != null -> detailsDockBackdrop
        detailsEdgeBackgroundLayer != null && edgeContentLayer != null ->
            rememberCombinedBackdrop(detailsEdgeBackgroundLayer, edgeContentLayer)
        else -> null
    }
    val routeLiquidGlassSourceModifier = if (
        isIosStyle && routeLayerBackdrop != null
    ) {
        Modifier.layerBackdrop(routeLayerBackdrop)
    } else {
        Modifier
    }
    val detailsBackgroundSourceModifier = if (detailsEdgeBackgroundLayer != null) {
        Modifier.layerBackdrop(detailsEdgeBackgroundLayer)
    } else {
        Modifier
    }
    val effectivePanoramaInfoCardMidPx = if (
        panoramaPrefs.isScrollLinkedEnabled &&
        initialInfoCardMidPx.isFinite()
    ) {
        initialInfoCardMidPx
    } else {
        infoCardMidPx
    }
    val shouldLimitPanoramaToInfoCardMidpoint =
        panoramaPrefs.limitToInfoCardMidpoint && effectivePanoramaInfoCardMidPx.isFinite()
    val panoramaMaxHeightPx = if (shouldLimitPanoramaToInfoCardMidpoint) {
        effectivePanoramaInfoCardMidPx
    } else {
        null
    }
    val panoramaScrollLinkedTranslationPx = if (panoramaPrefs.isScrollLinkedEnabled) {
        if (isWideAdaptiveLayout) {
            -landscapeLeftScrollState.value.toFloat()
        } else {
            -scrollState.value.toFloat()
        }
    } else {
        0f
    }
    val panoramaFadeDistancePx = remember(density, isWideAdaptiveLayout, initialInfoCardTopPx) {
        when {
            initialInfoCardTopPx.isFinite() -> initialInfoCardTopPx.coerceAtLeast(with(density) { 180.dp.toPx() })
            isWideAdaptiveLayout -> with(density) { 260.dp.toPx() }
            else -> with(density) { 180.dp.toPx() }
        }
    }
    val panoramaContentAlphaProvider = remember(
        panoramaPrefs.isScrollLinkedEnabled,
        isWideAdaptiveLayout,
        scrollState,
        landscapeLeftScrollState,
        panoramaFadeDistancePx,
    ) {
        if (panoramaPrefs.isScrollLinkedEnabled) {
            null
        } else {
            {
                val scrollValue = if (isWideAdaptiveLayout) {
                    landscapeLeftScrollState.value
                } else {
                    scrollState.value
                }
                val fadeProgress = easedOpacityProgress(scrollValue / panoramaFadeDistancePx)
                (1f - fadeProgress).coerceIn(0f, 1f)
            }
        }
    }

    CompositionLocalProvider(
        LocalDetailsReveal provides reveal,
        LocalDetailsBuild provides build,
        LocalLiquidGlassBackdrop provides detailsBackgroundBackdrop,
        LocalLiquidGlassLayerBackdrop provides detailsBackgroundBackdrop,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(routeLiquidGlassSourceModifier)
                .graphicsLayer {
                    // The wide panes and shared cover already have their own layers on both legs.
                    compositingStrategy = if (!editionPolicy.isPureEdition &&
                        reveal == null && !isWideAdaptiveLayout && routeTransition != null &&
                        (routeTransition.currentState != routeTransition.targetState || routeTransition.isRunning)
                    ) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                },
        ) {
            if (reveal != null) {
                Box(Modifier.matchParentSize().dimOrigin(reveal).background(baseDetailsSurfaceColor))
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .detailsReveal(RevealGroup.Artwork)
                    .then(detailsBackgroundSourceModifier),
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(detailsBackgroundColor),
                )
                if (panoramaPrefs.isEnabled) {
                    if (hasPanoramaSource) {
                        val panoramaPlaceholderCacheKey = remember(content?.source?.name, content?.url, normalizedFallbackCoverUrl) {
                            sharedCoverMemoryCacheKey(
                                sourceName = content?.source?.name,
                                ownerKey = content?.url,
                                url = normalizedFallbackCoverUrl,
                            )
                            }
                        val request = remember(content?.source?.name, content?.url, currentPanoramaCoverUrl) {
                            currentPanoramaCoverUrl?.let { coverUrl ->
                                val panoramaCacheKey = sharedCoverMemoryCacheKey(
                                    sourceName = content?.source?.name,
                                    ownerKey = content?.url,
                                    url = coverUrl,
                                )
                                ImageRequest.Builder(context)
                                    .data(coverUrl)
                                    .memoryCacheKey(panoramaCacheKey)
                                    .diskCacheKey(panoramaCacheKey)
                                    .apply { content?.let { mangaExtra(it) } }
                                    .build()
                            }
                        }
                        if (mediaStylePolicy.useVideoHeroBackdrop) {
                            val isFullScreenVideoHero = !panoramaPrefs.limitToInfoCardMidpoint
                            val videoHeroHeight = if (isWideAdaptiveLayout) {
                                400.dp
                            } else {
                                compactPanoramaTopBarInset + 360.dp
                            }
                            val videoFadeDistancePx = if (isFullScreenVideoHero) {
                                panoramaFadeDistancePx
                            } else {
                                with(density) { 220.dp.toPx() }
                            }
                            val videoBlurRadius = (18f * (panoramaPrefs.blurPercent / 100f).coerceIn(0.4f, 1.5f)).dp
                            VideoDetailsBackdrop(
                                model = request,
                                placeholderMemoryCacheKey = panoramaPlaceholderCacheKey,
                                snapshotKey = sharedElementKey,
                                backgroundColor = detailsBackgroundColor,
                                height = videoHeroHeight,
                                scrollOffsetPxProvider = {
                                    if (isWideAdaptiveLayout) {
                                        landscapeLeftScrollState.value.toFloat()
                                    } else {
                                        scrollState.value.toFloat()
                                    }
                                },
                                fadeDistancePx = videoFadeDistancePx,
                                fullScreen = isFullScreenVideoHero,
                                scrollLinked = panoramaPrefs.isScrollLinkedEnabled,
                                blurRadius = videoBlurRadius,
                                animateMotion = panoramaPrefs.isAnimationEnabled,
                                animationSpeedPercent = panoramaPrefs.animationSpeedPercent,
                                onLoadError = {
                                    if (!hasPanoramaLoadFailed && normalizedFallbackCoverUrl != null && normalizedFallbackCoverUrl != normalizedPrimaryCoverUrl) {
                                        hasPanoramaLoadFailed = true
                                    }
                                },
                            )
                        } else {
                            AnimatedPanoramaBackdrop(
                                prefs = panoramaPrefs,
                                model = request,
                                placeholderMemoryCacheKey = panoramaPlaceholderCacheKey,
                                snapshotKey = sharedElementKey,
                                contentAlpha = 1f,
                                contentAlphaProvider = panoramaContentAlphaProvider,
                                backgroundColor = detailsBackgroundColor,
                                crossfadeEnabled = false,
                                onLoadError = {
                                    if (!hasPanoramaLoadFailed && normalizedFallbackCoverUrl != null && normalizedFallbackCoverUrl != normalizedPrimaryCoverUrl) {
                                        hasPanoramaLoadFailed = true
                                    }
                                },
                                fadeToBackground = true,
                                cacheMovingArtwork = isIosStyle && !isWideAdaptiveLayout,
                                downsampleBlur = resolvePanoramaDownsampleBlur(
                                    isWideAdaptiveLayout = isWideAdaptiveLayout,
                                    isIosStyle = isIosStyle,
                                    isPureEdition = editionPolicy.isPureEdition,
                                ),
                                maxHeightPx = panoramaMaxHeightPx,
                                scrollLinkedTranslationYPx = panoramaScrollLinkedTranslationPx,
                                modifier = Modifier,
                            )
                        }
                    }
                }
            }
            val commonTopBar: @Composable () -> Unit = {
                val titleAlpha = ((toolbarTitleProgressProvider() - 0.82f) / 0.18f).coerceIn(0f, 1f)
                val panoramaTopBarContainerColor = if (panoramaPrefs.isEnabled) {
                    MaterialTheme.colorScheme.surfaceContainer
                } else {
                    null
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coordinates ->
                            val bottom = coordinates.boundsInRoot().bottom
                            detailsScreenState.setToolbarBottomPx(bottom)
                            if (bottom.isFinite() && bottom > 0f) {
                                detailsScreenState.setLastToolbarBottomPx(bottom)
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .detailsReveal(RevealGroup.Toolbar)
                            .statusBarsPadding()
                            .height(interfaceStyleTokens.mainTopBarHeight)
                            .padding(
                                horizontal = if (isWideAdaptiveLayout) {
                                    0.dp
                                } else {
                                    CompactTopBarHorizontalPadding
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CompactTopBarItemSpacing),
                    ) {
                        TopBarControlSurface(
                            fallbackContainerColor = panoramaTopBarContainerColor,
                            shadowElevation = DetailsTopChromeShadowElevation,
                        ) {
                            CompositionLocalProvider(
                                LocalMinimumInteractiveComponentSize provides interfaceStyleTokens.topBarButtonSize,
                            ) {
                                DetailsChromeButton(
                                    onClick = handleBackPress,
                                    modifier = Modifier.size(interfaceStyleTokens.topBarButtonSize),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.back),
                                        modifier = Modifier.size(interfaceStyleTokens.topBarIconSize),
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = toolbarTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.graphicsLayer {
                                    alpha = titleAlpha
                                },
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }

                        TopBarControlSurface(
                            fallbackContainerColor = panoramaTopBarContainerColor,
                            shadowElevation = DetailsTopChromeShadowElevation,
                        ) {
                            CompositionLocalProvider(
                                LocalMinimumInteractiveComponentSize provides interfaceStyleTokens.topBarButtonSize,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(interfaceStyleTokens.topBarButtonSize)
                                        .padding(horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    activeSpaceId?.let { spaceId ->
                                        DetailsChromeButton(
                                            onClick = onSpaceSwitcherClick,
                                            modifier = Modifier.size(interfaceStyleTokens.topBarButtonSize),
                                        ) {
                                            SpaceSwitcherIcon(
                                                activeSpaceId = spaceId,
                                                modifier = Modifier.size(interfaceStyleTokens.topBarIconSize),
                                            )
                                        }
                                    }
                                    DetailsChromeButton(
                                        onClick = {
                                            detailsScreenState.setShowShareOptions(true)
                                        },
                                        modifier = Modifier.size(interfaceStyleTokens.topBarButtonSize),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = stringResource(R.string.share),
                                            modifier = Modifier.size(interfaceStyleTokens.topBarIconSize),
                                        )
                                    }
                                    if (isWorkActionEnabled) {
                                        DetailsChromeButton(
                                            onClick = {
                                                handleActionClick(DetailsAction.Download)
                                            },
                                            modifier = Modifier.size(interfaceStyleTokens.topBarButtonSize),
                                        ) {
                                            Icon(
                                                painter = rememberSafePainter(R.drawable.ic_download),
                                                contentDescription = stringResource(R.string.download),
                                                modifier = Modifier.size(interfaceStyleTokens.topBarIconSize),
                                            )
                                        }
                                    }
                                    DetailsOverflowMenu(
                                        contentTitle = content?.title,
                                        showTranslateAction = showTranslateAction,
                                        hasTranslationCache = hasTranslationCache,
                                        isShowingTranslation = isShowingTranslation,
                                        isTranslating = isTranslating,
                                        hasMetadataBrowserTarget = metadataBrowserTarget != null,
                                        hasLocalBrowserTarget = isWorkActionEnabled && localBrowserTarget != null,
                                        localBrowserTitleRes = when (contentType) {
                                            ContentType.VIDEO,
                                            ContentType.HENTAI_VIDEO -> R.string.open_playback_page_in_browser
                                            else -> R.string.open_reading_page_in_browser
                                        },
                                        hasOnlineVariant = isWorkActionEnabled && remoteContent != null,
                                        isReadingRecordAvailable = isWorkActionEnabled,
                                        isDeleteLocalAvailable = isWorkActionEnabled && content?.source == LocalMangaSource,
                                        isEditOverrideAvailable = isWorkActionEnabled && content != null,
                                        onChooseCover = coverOptions?.takeIf { isWorkActionEnabled && it.canChoose }?.let {
                                            { coverChooserWorkId = it.workId }
                                        },
                                        isShortcutSupported = isWorkActionEnabled && isShortcutSupported && content != null,
                                        isNsfw = content?.isNsfw() == true,
                                        novelAutoDownloadEnabled = novelAutoDownloadPolicies[autoDownloadNovel?.id] == true,
                                        onToggleNovelAutoDownload = autoDownloadNovel?.takeIf { isWorkActionEnabled }?.let { novel ->
                                            { viewModel.toggleNovelAutoDownload(novel) }
                                        },
                                        onDeleteLocalRequest = { handleActionClick(DetailsAction.DeleteLocal) },
                                        onActionClick = { action ->
                                            when (action) {
                                                is DetailsAction.OpenMetadataInBrowser -> {
                                                    metadataBrowserTarget?.let {
                                                        handleActionClick(
                                                            DetailsAction.OpenBrowserPage(
                                                                it.url,
                                                                it.source,
                                                                it.title,
                                                            ),
                                                        )
                                                    }
                                                }

                                                is DetailsAction.OpenLocalSourceInBrowser -> {
                                                    localBrowserTarget?.let {
                                                        handleActionClick(
                                                            DetailsAction.OpenBrowserPage(
                                                                it.url,
                                                                it.source,
                                                                it.title,
                                                            ),
                                                        )
                                                    }
                                                }

                                                else -> handleActionClick(action)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isWideAdaptiveLayout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(wideEdgePanesLayer?.let { Modifier.layerBackdrop(it) } ?: Modifier),
                ) {
                    TabletDetailsPanes(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.displayCutout)
                            .padding(
                                horizontal = CompactTopBarHorizontalPadding,
                                vertical = 8.dp,
                            ),
                        summary = { paneModifier ->
                            Scaffold(
                                modifier = paneModifier,
                                containerColor = Color.Transparent,
                                snackbarHost = { KototoroSnackbarHost(snackbarHostState) },
                                topBar = {
                                    CompositionLocalProvider(
                                        LocalLiquidGlassBackdrop provides detailsDockBackdrop,
                                        LocalLiquidGlassLayerBackdrop provides detailsContentBackdrop,
                                    ) {
                                        commonTopBar()
                                    }
                                },
                            ) { paddingValues ->
                                val layoutDirection = LocalLayoutDirection.current
                                // Let the initial space below the floating toolbar scroll away with the summary.
                                val summaryPadding = if (isIosStyle) {
                                    PaddingValues(
                                        start = paddingValues.calculateStartPadding(layoutDirection),
                                        end = paddingValues.calculateEndPadding(layoutDirection),
                                        bottom = paddingValues.calculateBottomPadding(),
                                    )
                                } else {
                                    paddingValues
                                }
                                val toolbarSpacing = if (isIosStyle) paddingValues.calculateTopPadding() else 0.dp
                                KototoroPullToRefreshBox(
                                    isRefreshing = isLoading,
                                    onRefresh = { viewModel.reload() },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .then(
                                            if (detailsContentBackdrop != null) {
                                                Modifier.layerBackdrop(detailsContentBackdrop)
                                            } else {
                                                Modifier
                                            },
                                        ),
                                    indicatorTopInset = paddingValues,
                                ) {
                                    val cacheSummary = shouldCacheWideSummary(
                                        hasContentBackdrop = detailsContentBackdrop != null,
                                        showSummaryCards = showSummaryCards,
                                        glassRoute = currentGlassSurfaceRoute(summaryCardBackdrop, DetailsSummaryGlassRole),
                                    )
                                    DetailsScrollableContent(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(
                                                if (cacheSummary) {
                                                    Modifier.graphicsLayer {
                                                        compositingStrategy = CompositingStrategy.Offscreen
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                        scrollState = landscapeLeftScrollState,
                                        videoPlaybackCardColor = videoPlaybackCardColor,
                                        contentPadding = summaryPadding,
                                        outerHorizontalPadding = 0.dp,
                                        headerTopSpacing = landscapeHeaderTopSpacing + toolbarSpacing,
                                        bottomSpacerHeight = 40.dp,
                                        preferLightweightFirstFrame = false,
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
                                        relatedContent = relatedContent,
                                        supplementalMetadataProperties = supplementalMetadataProperties,
                                        supplementalSections = supplementalSections,
                                        supplementalActions = supplementalActions,
                                        supplementalCommentThreads = supplementalCommentThreads,
                                        supplementalCommentsUrl = supplementalCommentsUrl,
                                        supplementalReviews = supplementalReviews,
                                        supplementalReviewsUrl = supplementalReviewsUrl,
                                        trackerCommentCount = supplementalCommentThreads.size,
                                        trackerReviewCount = supplementalReviews.size,
                                        showUnboundTrackingAutoMatch = isUnboundTracking,
                                        unboundMatchEnabledSources = readingSearchSources,
                                        unboundMatchSearchSections = readingSearchSections,
                                        unboundMatchIsLoading = readingSearchLoading,
                                        unboundMatchHasSearched = readingSearchHasSearched,
                                        onSelectAutoMatchedSource = { candidate ->
                                            viewModel.switchReadingSource(candidate)
                                        },
                                        onRetryAutoMatch = viewModel::searchReadingBindings,
                                        resolvedContentType = contentType,
                                        resolvedMetadataLanguage = resolvedMetadataLanguage,
                                        resolvedReadingLanguage = resolvedReadingLanguage,
                                        entityRelationSections = entityRelationSections,
                                        translatedTitle = translatedTitle,
                                        translatedDescription = translatedDescription,
                                        isShowingTranslation = isShowingTranslation,
                                        panoramaEnabled = panoramaPrefs.isEnabled,
                                        showSummaryCards = showSummaryCards,
                                        summaryCardBackdrop = summaryCardBackdrop,
                                        settings = settings,
                                        collapseProgressProvider = remember { { 0f } },
                                        coverVisualAlphaProvider = remember { { 1f } },
                                        coverUrl = headerCoverUrl,
                                        fallbackCoverUrl = normalizedFallbackCoverUrl,
                                        content = content,
                                        isTemporaryReadOnly = isTemporaryReadOnly,
                                        isWorkDetails = isWorkDetails,
                                        savedElsewhere = savedElsewhere,
                                        onOpenFavourite = { appRouter.openDetails(it) },
                                        sourceHealthNotice = noticeMessage,
                                        onMigrateSource = onMigrateSource,
                                        onDisableSourceNotice = onDisableSourceNotice,
                                        sharedElementKey = sharedElementKey,
                                        pendingTagSearch = { detailsScreenState.setPendingTagSearch(it) },
                                        pendingAuthorSearch = { author, source ->
                                            detailsScreenState.setPendingAuthorSearch(PendingAuthorSearch(author = author, source = source))
                                        },
                                        onInfoCardBoundsSync = syncInfoCardBounds,
                                        onFavoriteClick = { startFavouriteFlow(true) },
                                        onFavoriteLongClick = { startFavouriteFlow(false) },
                                        onSupplementalRelationClick = { item ->
                                            when {
                                                shouldOpenTrackingRelationSheet(item) -> {
                                                    detailsScreenState.setSelectedSupplementalRelationItem(item)
                                                }
                                                !item.url.isNullOrBlank() -> {
                                                    handleActionClick(DetailsAction.OpenWebUrl(item.url))
                                                }
                                            }
                                        },
                                        onOpenMetadataSourceSheet = {
                                            if (!isTemporaryReadOnly) {
                                                trackingPanelServiceId = null
                                                detailsScreenState.setShowMetadataSourceDialog(true)
                                            }
                                        },
                                        onOpenReadingSourceSheet = {
                                            if (isWorkActionEnabled) detailsScreenState.setShowReadingSourceDialog(true)
                                        },
                                        onUpdateLinkedTrackingStatus = { linked, status ->
                                            viewModel.updateScrobbling(
                                                scrobblerServiceId = linked.service.id,
                                                rating = linked.rating ?: 0f,
                                                status = status,
                                            )
                                        },
                                        onUpdateReadingStatus = viewModel::updateUnifiedReadingStatus,
                                        onUpdateUnifiedRating = viewModel::updateUnifiedRating,
                                        onUpdateTrackerRating = viewModel::updateTrackerRating,
                                        onEntityClick = openEntityRelationItem,
                                        onActionClick = handleActionClick,
                                        isWideAdaptiveLayout = true,
                                        mediaStylePolicy = mediaStylePolicy,
                                        chapters = chapters,
                                        branches = branches,
                                        selectedBranch = selectedBranch,
                                        isChaptersReversed = isChaptersReversed,
                                        onSelectBranch = viewModel::setSelectedBranch,
                                        onToggleChaptersReversed = { viewModel.setChaptersReversed(!isChaptersReversed) },
                                        onOpenChapter = openChapterById,
                                        onPlayFromFirstClick = playFromFirstEpisode,
                                    )
                                }
                            }
                        },
                        chapters = if (isWorkDetails) ({ paneModifier ->
                            val widePaneTopPadding = statusBarTopPadding +
                                (interfaceStyleTokens.mainTopBarHeight - interfaceStyleTokens.topBarButtonSize) / 2
                            Surface(
                                modifier = paneModifier
                                    .detailsReveal(RevealGroup.Dock)
                                    .padding(
                                        top = widePaneTopPadding,
                                        bottom = navigationBarBottomPadding,
                                    ),
                                color = Color.Transparent,
                                shape = RoundedCornerShape(28.dp),
                                tonalElevation = 0.dp,
                            ) {
                                DetailsPartHost(DetailsPart.Dock) {
                                    CompositionLocalProvider(
                                        LocalLiquidGlassBackdrop provides detailsBackgroundBackdrop,
                                        LocalLiquidGlassLayerBackdrop provides detailsBackgroundBackdrop,
                                    ) {
                                        DetailsPaneContent(
                                        detailsPaneState = detailsPaneState,
                                        contentType = contentType,
                                        historyInfo = historyInfo,
                                        branches = branches,
                                        isLoading = isLoading,
                                        viewModel = viewModel,
                                        pagesViewModel = pagesViewModel,
                                        bookmarksViewModel = bookmarksViewModel,
                                        settings = settings,
                                        appRouter = appRouter,
                                        pageSaveHelper = pageSaveHelper,
                                        metadataChapterTabs = metadataChapterTabs,
                                        readingChapterTabs = readingChapterTabs,
                                        onSelectMetadataChapterTab = { tab ->
                                            val matchingOption = metadataSourceOptions.firstOrNull { option -> option.key == tab.key }
                                                ?: return@DetailsPaneContent
                                            viewModel.selectMetadataSource(matchingOption)
                                        },
                                        // A single reading source: its chapter tab has nothing to switch to.
                                        onSelectReadingChapterTab = {},
                                        onChooseReadingSource = chooseReadingSource,
                                        selectedTabId = sheetTabSelection,
                                        availableTabIds = availableTabIds,
                                        isSheetFullyExpanded = false,
                                        sheetExpansionProgressProvider = remember { { 0f } },
                                        isChapterSearchAvailable = chapterEmptyReason == null,
                                        isChaptersReversed = isChaptersReversed,
                                        isChaptersInGridView = isChaptersInGridView,
                                        isHideReadChapters = isHideReadChapters,
                                        isKeepReadChaptersDimmed = isKeepReadChaptersDimmed,
                                        isMergeRepeatedChapters = isMergeRepeatedChapters,
                                        showMergeRepeatedChapters = showMergeRepeatedChapters,
                                        isDownloadedOnly = isDownloadedOnly,
                                        isDownloadedFilterVisible = mangaDetails?.local != null,
                                        pageGridSizeValue = pageGridSizeValue,
                                        chapterGridSizeValue = chapterGridSizeValue,
                                        pageThumbnailAspectRatio = pageThumbnailAspectRatioValue,
                                        isPageThumbnailsFitPreview = isPageThumbnailsFitPreview,
                                        onChapterQueryChange = updateChapterQuery,
                                        onChapterSearchToggle = toggleChapterSearch,
                                        onToggleChaptersReversed = { viewModel.setChaptersReversed(!isChaptersReversed) },
                                        onToggleChaptersGrid = { viewModel.setChaptersInGridView(!isChaptersInGridView) },
                                        onToggleHideReadChapters = { viewModel.setHideReadChapters(!isHideReadChapters) },
                                        onToggleKeepReadChaptersDimmed = { viewModel.setKeepReadChaptersDimmed(!isKeepReadChaptersDimmed) },
                                        onToggleMergeRepeatedChapters = { viewModel.setMergeRepeatedChapters(!isMergeRepeatedChapters) },
                                        onToggleDownloadedOnly = { viewModel.isDownloadedOnly.value = !isDownloadedOnly },
                                        onPageGridSizeChange = updatePageGridSize,
                                        onChapterGridSizeChange = updateChapterGridSize,
                                        onPageThumbnailAspectRatioChange = updatePageThumbnailAspectRatio,
                                        onTogglePageThumbnailsFitPreview = togglePageThumbnailsFitPreview,
                                        showCollapsedHandle = false,
                                        isModernDetailsDockEnabled = false,
                                        isModernDockCompact = false,
                                        onSelectedTabIdChange = persistSelectedPaneTab,
                                        onActionClick = handleActionClick,
                                        isSidePaneEntered = isSidePaneEntered,
                                        onSidePaneEntered = { isSidePaneEntered = true },
                                        )
                                    }
                                }
                            }
                        }) else null,
                    )
                }
            } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { size ->
                        detailsPaneState.onHostHeightChanged(size.height.toFloat())
                    },
            ) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                ) { paddingValues ->
                            KototoroPullToRefreshBox(
                                isRefreshing = isLoading,
                                onRefresh = { viewModel.reload() },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (detailsContentBackdrop != null) {
                                            Modifier.layerBackdrop(detailsContentBackdrop)
                                        } else {
                                            Modifier
                                        },
                                    ),
                        indicatorTopInset = paddingValues,
                    ) {
                        DetailsScrollableContent(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val expansion = compactSheetExpansionProgressProvider()
                                        alpha = (1f - expansion).coerceIn(0f, 1f)
                                        // The collapsed pills and the moving sheet have separate glass settings.
                                        val cacheSummary = isIosStyle && shouldCacheCompactSummary(
                                            captureEdge = captureDetailsEdge,
                                            toolbarGlass = toolbarGlass,
                                            bottomBarGlass = bottomBarGlass,
                                            bottomPanelGlass = bottomPanelGlass,
                                            modernDock = isModernDetailsDockEnabled,
                                            expansionProgress = expansion,
                                        )
                                        compositingStrategy = if (cacheSummary) {
                                            CompositingStrategy.Offscreen
                                        } else {
                                            CompositingStrategy.Auto
                                        }
                                    },
                                scrollState = scrollState,
                                videoPlaybackCardColor = videoPlaybackCardColor,
                                contentPadding = paddingValues,
                                headerTopSpacing = detailsHeaderTopSpacing,
                                bottomSpacerHeight = if (isWorkDetails) compactPaneCollapsedHeight + 28.dp else 28.dp,
                                preferLightweightFirstFrame = false,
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
                                relatedContent = relatedContent,
                                supplementalMetadataProperties = supplementalMetadataProperties,
                                supplementalSections = supplementalSections,
                                supplementalActions = supplementalActions,
                                supplementalCommentThreads = supplementalCommentThreads,
                                supplementalCommentsUrl = supplementalCommentsUrl,
                                supplementalReviews = supplementalReviews,
                                supplementalReviewsUrl = supplementalReviewsUrl,
                                trackerCommentCount = supplementalCommentThreads.size,
                                trackerReviewCount = supplementalReviews.size,
                                showUnboundTrackingAutoMatch = isUnboundTracking,
                                unboundMatchEnabledSources = readingSearchSources,
                                unboundMatchSearchSections = readingSearchSections,
                                unboundMatchIsLoading = readingSearchLoading,
                                unboundMatchHasSearched = readingSearchHasSearched,
                                onSelectAutoMatchedSource = { candidate ->
                                    viewModel.switchReadingSource(candidate)
                                },
                                onRetryAutoMatch = viewModel::searchReadingBindings,
                                resolvedContentType = contentType,
                                resolvedMetadataLanguage = resolvedMetadataLanguage,
                                resolvedReadingLanguage = resolvedReadingLanguage,
                                entityRelationSections = entityRelationSections,
                                translatedTitle = translatedTitle,
                                translatedDescription = translatedDescription,
                                isShowingTranslation = isShowingTranslation,
                                panoramaEnabled = panoramaPrefs.isEnabled,
                                showSummaryCards = showSummaryCards,
                                summaryCardBackdrop = summaryCardBackdrop,
                                settings = settings,
                                collapseProgressProvider = compactCollapseProgressProvider,
                                coverVisualAlphaProvider = headerCoverVisualAlphaProvider,
                                coverUrl = headerCoverUrl,
                                fallbackCoverUrl = normalizedFallbackCoverUrl,
                                content = content,
                                isTemporaryReadOnly = isTemporaryReadOnly,
                                isWorkDetails = isWorkDetails,
                                savedElsewhere = savedElsewhere,
                                onOpenFavourite = { appRouter.openDetails(it) },
                                sourceHealthNotice = noticeMessage,
                                onMigrateSource = onMigrateSource,
                                onDisableSourceNotice = onDisableSourceNotice,
                                sharedElementKey = sharedElementKey,
                                pendingTagSearch = { detailsScreenState.setPendingTagSearch(it) },
                                pendingAuthorSearch = { author, source ->
                                    detailsScreenState.setPendingAuthorSearch(PendingAuthorSearch(author = author, source = source))
                                },
                                onInfoCardBoundsSync = syncInfoCardBounds,
                                onFavoriteClick = { startFavouriteFlow(true) },
                                onFavoriteLongClick = { startFavouriteFlow(false) },
                                onSupplementalRelationClick = { item ->
                                    when {
                                        shouldOpenTrackingRelationSheet(item) -> {
                                            detailsScreenState.setSelectedSupplementalRelationItem(item)
                                        }
                                        !item.url.isNullOrBlank() -> {
                                            handleActionClick(DetailsAction.OpenWebUrl(item.url))
                                        }
                                    }
                                },
                                onOpenMetadataSourceSheet = {
                                    if (!isTemporaryReadOnly) {
                                        trackingPanelServiceId = null
                                        detailsScreenState.setShowMetadataSourceDialog(true)
                                    }
                                },
                                onOpenReadingSourceSheet = {
                                    if (isWorkActionEnabled) detailsScreenState.setShowReadingSourceDialog(true)
                                },
                                onUpdateLinkedTrackingStatus = { linked, status ->
                                    viewModel.updateScrobbling(
                                        scrobblerServiceId = linked.service.id,
                                        rating = linked.rating ?: 0f,
                                        status = status,
                                    )
                                },
                                onUpdateReadingStatus = viewModel::updateUnifiedReadingStatus,
                                onUpdateUnifiedRating = viewModel::updateUnifiedRating,
                                onUpdateTrackerRating = viewModel::updateTrackerRating,
                                onEntityClick = openEntityRelationItem,
                                onActionClick = handleActionClick,
                                isWideAdaptiveLayout = false,
                                mediaStylePolicy = mediaStylePolicy,
                                chapters = chapters,
                                branches = branches,
                                selectedBranch = selectedBranch,
                                isChaptersReversed = isChaptersReversed,
                                onSelectBranch = viewModel::setSelectedBranch,
                                onToggleChaptersReversed = { viewModel.setChaptersReversed(!isChaptersReversed) },
                                onOpenChapter = openChapterById,
                                onPlayFromFirstClick = playFromFirstEpisode,
                            )
                    }
                }
                if (isWorkDetails) {
                    if (compactPaneAnchor == CompactDetailsPaneAnchor.Hovered) {
                        // The pane sits above this layer, so its drag and scroll gestures hit it first.
                        Box(
                            Modifier
                                .matchParentSize()
                                .pointerInput(detailsPaneState) {
                                    detectTapGestures {
                                        detailsPaneState.animateTo(CompactDetailsPaneAnchor.Collapsed)
                                    }
                                },
                        )
                    }
                    val isVideoHeroPlayVisible by remember(
                        mediaStylePolicy,
                        panoramaPrefs.isEnabled,
                        isWideAdaptiveLayout,
                        density,
                    ) {
                        derivedStateOf {
                            if (!mediaStylePolicy.useCenteredHeroHeader || !panoramaPrefs.isEnabled || isWideAdaptiveLayout) {
                                false
                            } else {
                                val thresholdPx = with(density) { 260.dp.toPx() }
                                scrollState.value < thresholdPx && !isCompactPaneFullyExpanded
                            }
                        }
                    }
                    DetailsPartHost(DetailsPart.Dock) {
                        DetailsPaneHost(
                            state = detailsPaneState,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .then(if (isModernDetailsDockEnabled) Modifier else Modifier.detailsReveal(RevealGroup.Dock))
                                .zIndex(1f),
                        ) {
                                    CompositionLocalProvider(
                                        LocalLiquidGlassBackdrop provides detailsDockBackdrop,
                                        LocalLiquidGlassLayerBackdrop provides detailsBackgroundBackdrop,
                                    ) {
                                DetailsPaneContent(
                                detailsPaneState = detailsPaneState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(compactPaneHeight),
                                contentType = contentType,
                                historyInfo = historyInfo,
                                branches = branches,
                                isLoading = isLoading,
                                viewModel = viewModel,
                                pagesViewModel = pagesViewModel,
                                bookmarksViewModel = bookmarksViewModel,
                                settings = settings,
                                appRouter = appRouter,
                                pageSaveHelper = pageSaveHelper,
                                metadataChapterTabs = metadataChapterTabs,
                                readingChapterTabs = readingChapterTabs,
                                onSelectMetadataChapterTab = { tab ->
                                    val matchingOption = metadataSourceOptions.firstOrNull { option -> option.key == tab.key } ?: return@DetailsPaneContent
                                    viewModel.selectMetadataSource(matchingOption)
                                },
                                // A single reading source: its chapter tab has nothing to switch to.
                                onSelectReadingChapterTab = {},
                                onChooseReadingSource = chooseReadingSource,
                                selectedTabId = sheetTabSelection,
                                availableTabIds = availableTabIds,
                                isSheetFullyExpanded = isCompactPaneFullyExpanded,
                                sheetExpansionProgressProvider = compactSheetExpansionProgressProvider,
                                isChapterSearchAvailable = chapterEmptyReason == null,
                                isChaptersReversed = isChaptersReversed,
                                isChaptersInGridView = isChaptersInGridView,
                                isHideReadChapters = isHideReadChapters,
                                isKeepReadChaptersDimmed = isKeepReadChaptersDimmed,
                                isMergeRepeatedChapters = isMergeRepeatedChapters,
                                showMergeRepeatedChapters = showMergeRepeatedChapters,
                                isDownloadedOnly = isDownloadedOnly,
                                isDownloadedFilterVisible = mangaDetails?.local != null,
                                pageGridSizeValue = pageGridSizeValue,
                                chapterGridSizeValue = chapterGridSizeValue,
                                pageThumbnailAspectRatio = pageThumbnailAspectRatioValue,
                                isPageThumbnailsFitPreview = isPageThumbnailsFitPreview,
                                onChapterQueryChange = updateChapterQuery,
                                onChapterSearchToggle = toggleChapterSearch,
                                onToggleChaptersReversed = { viewModel.setChaptersReversed(!isChaptersReversed) },
                                onToggleChaptersGrid = { viewModel.setChaptersInGridView(!isChaptersInGridView) },
                                onToggleHideReadChapters = { viewModel.setHideReadChapters(!isHideReadChapters) },
                                onToggleKeepReadChaptersDimmed = { viewModel.setKeepReadChaptersDimmed(!isKeepReadChaptersDimmed) },
                                onToggleMergeRepeatedChapters = { viewModel.setMergeRepeatedChapters(!isMergeRepeatedChapters) },
                                onToggleDownloadedOnly = { viewModel.isDownloadedOnly.value = !isDownloadedOnly },
                                onPageGridSizeChange = updatePageGridSize,
                                onChapterGridSizeChange = updateChapterGridSize,
                                onPageThumbnailAspectRatioChange = updatePageThumbnailAspectRatio,
                                onTogglePageThumbnailsFitPreview = togglePageThumbnailsFitPreview,
                                showCollapsedHandle = true,
                                isModernDetailsDockEnabled = isModernDetailsDockEnabled,
                                isModernDockCompact = isModernDockCompact,
                                hidePrimaryReadDock = isVideoHeroPlayVisible,
                                onSelectedTabIdChange = persistSelectedPaneTab,
                                onActionClick = handleActionClick,
                                )
                            }
                        }
                    }
                }
                // Hosted above the pane: inside the Scaffold the bottom dock drew over it.
                KototoroSnackbarHost(
                    snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (isWorkDetails) compactPaneCollapsedHeight else navigationBarBottomPadding)
                        .zIndex(2f),
                )
            }
            val detailsImmersiveStrength = ((LocalGlassPrefs.current?.immersiveStrengthPercent ?: 65).coerceIn(0, 100)) / 100f
            val detailsImmersiveBase = detailsBackgroundColor
            val detailsEdgeTintScale = if (detailsEdgeBackdrop != null) ImmersiveEdgeBlurTintScale else 1f
            val detailsTopImmersiveHeight = with(density) {
                val sbPx = statusBarTopPadding.roundToPx()
                val tbPx = interfaceStyleTokens.mainTopBarHeight.roundToPx()
                val overflowPx = 6.dp.roundToPx()
                (sbPx + tbPx + overflowPx).coerceAtLeast(sbPx + overflowPx).toDp()
            }
            if (detailsEdgeBackdrop != null) {
                DetailsTopEdgeBlur(
                    backdrop = detailsEdgeBackdrop,
                    height = detailsTopImmersiveHeight + ImmersiveEdgeFeatherExtension,
                    radius = detailsEdgeBlurRadius,
                    progress = edgeProgress,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .detailsReveal(RevealGroup.Artwork)
                        .fillMaxWidth(),
                )
            }
            if (edgeVisible) {
                ImmersiveEdgeGradient(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .detailsReveal(RevealGroup.Artwork)
                        .graphicsLayer { alpha = edgeProgress() },
                    height = detailsTopImmersiveHeight + ImmersiveEdgeFeatherExtension,
                    color = detailsImmersiveBase.copy(
                        alpha = (0.72f + (0.98f - 0.72f) * detailsImmersiveStrength) * detailsEdgeTintScale,
                    ),
                    edge = ImmersiveEdge.TOP,
                )
            }
            // This overlay belongs to the compact branch. The wide summary Scaffold owns its toolbar.
            if (compactPaneAnchor != CompactDetailsPaneAnchor.Full) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            alpha = (1f - compactSheetExpansionProgressProvider()).coerceIn(0f, 1f)
                        },
                ) {
                    // Reuse the dock's combined backdrop so scrolled cards can refract through these controls.
                    DetailsPartHost(DetailsPart.Toolbar) {
                        CompositionLocalProvider(LocalLiquidGlassBackdrop provides detailsDockBackdrop) {
                            commonTopBar()
                        }
                    }
                }
            }
            }

            pendingAuthorSearch?.let { pending ->
            SearchTargetDialog(
                iconRes = R.drawable.ic_user,
                title = pending.author,
                sourceTitle = rememberResolvedSourceTitle(pending.source),
                onDismissRequest = { detailsScreenState.setPendingAuthorSearch(null) },
                onSearchOnSource = {
                    detailsScreenState.setPendingAuthorSearch(null)
                    handleActionClick(DetailsAction.SearchAuthorOnSource(pending.author, pending.source))
                },
                onSearchEverywhere = {
                    detailsScreenState.setPendingAuthorSearch(null)
                    handleActionClick(DetailsAction.SearchAuthorEverywhere(pending.author))
                },
            )
            }

            pendingTagSearch?.let { tag ->
            SearchTargetDialog(
                iconRes = R.drawable.ic_tag,
                title = tag.title,
                sourceTitle = rememberResolvedSourceTitle(tag.source),
                onDismissRequest = { detailsScreenState.setPendingTagSearch(null) },
                onSearchOnSource = {
                    detailsScreenState.setPendingTagSearch(null)
                    handleActionClick(DetailsAction.SearchTagOnSource(tag))
                },
                onSearchEverywhere = {
                    detailsScreenState.setPendingTagSearch(null)
                    handleActionClick(DetailsAction.SearchTagEverywhere(tag.title))
                },
            )
            }

            if (showShareOptions && content != null) {
            ShareOptionsDialog(
                title = content.title,
                sourceTitle = rememberResolvedSourceTitle(content.source),
                onDismissRequest = { detailsScreenState.setShowShareOptions(false) },
                onShareAppLink = {
                    detailsScreenState.setShowShareOptions(false)
                    handleActionClick(
                        DetailsAction.ShareLink(
                            title = content.title,
                            link = content.appUrl.toString(),
                        ),
                    )
                },
                onShareSourceLink = {
                    detailsScreenState.setShowShareOptions(false)
                    handleActionClick(
                        DetailsAction.ShareLink(
                            title = content.title,
                            link = content.publicUrl,
                        ),
                    )
                },
            )
            }

            if (showDeleteLocalDialog && content != null) {
            DeleteLocalDialog(
                title = content.title,
                onDismissRequest = { detailsScreenState.setShowDeleteLocalDialog(false) },
                onConfirm = {
                    detailsScreenState.setShowDeleteLocalDialog(false)
                    handleActionClick(DetailsAction.DeleteLocal)
                },
            )
            }

            val pendingDuplicateResult = if (pendingDuplicateCheck && content != null) duplicateResult else null
            LaunchedEffect(
                pendingDuplicateCheck,
                content?.id,
                pendingDuplicateResult,
                skipDuplicateSheet,
                saveToDefaultCategory,
            ) {
                if (
                    pendingDuplicateCheck &&
                    content != null &&
                    pendingDuplicateResult != null &&
                    (pendingDuplicateResult.isEmpty() || skipDuplicateSheet)
                ) {
                    pendingDuplicateCheck = false
                    if (saveToDefaultCategory) {
                        favouriteScope.launch {
                            if (!viewModel.saveToDefaultFavouriteCategory()) {
                                detailsScreenState.setShowFavoriteDialog(true)
                            }
                        }
                    } else {
                        detailsScreenState.setShowFavoriteDialog(true)
                    }
                }
            }
            if (
                pendingDuplicateCheck &&
                content != null &&
                pendingDuplicateResult != null &&
                pendingDuplicateResult.isNotEmpty() &&
                !skipDuplicateSheet
            ) {
                org.skepsun.kototoro.migration.ui.duplicate.DuplicateFavouriteSheet(
                    content = content,
                    duplicates = pendingDuplicateResult,
                    viewModel = duplicateViewModel,
                    onOpen = { id ->
                        pendingDuplicateCheck = false
                        appRouter.openDetails(id)
                    },
                    onAddAnyway = { skipDuplicateSheet = true },
                    onDismiss = { pendingDuplicateCheck = false },
                )
            }

            if (isWorkActionEnabled && coverOptions != null && coverOptions.workId == coverChooserWorkId) {
                DetailsCoverChooser(
                    options = coverOptions,
                    content = content,
                    metadataService = selectedMetadataOption?.trackingService,
                    onDismiss = { coverChooserWorkId = null },
                    onConfirm = { choice ->
                        coverChooserWorkId = null
                        viewModel.chooseDetailsCover(coverOptions.workId, choice)
                    },
                    onEdit = {
                        coverChooserWorkId = null
                        handleActionClick(DetailsAction.EditOverride)
                    },
                )
            }
            if (showFavoriteDialog && isWorkActionEnabled && content != null) {
            val allCategories by viewModel.allCategories.collectAsStateWithLifecycle()
            val hasHiddenCategories by viewModel.hasHiddenCategories.collectAsStateWithLifecycle()
            val memberCategoryIds = remember(favouriteCategories) {
                favouriteCategories.mapTo(mutableSetOf()) { it.id }
            }
            FavoriteCategoryDialog(
                contentTitle = content.title,
                allCategories = allCategories,
                memberCategoryIds = memberCategoryIds,
                onCategoryToggle = { categoryId, isChecked ->
                    viewModel.setFavouriteCategory(categoryId, isChecked)
                },
                onManageCategories = {
                    detailsScreenState.setShowFavoriteDialog(false)
                    viewModel.setShowAllCategories(false)
                    handleActionClick(DetailsAction.ManageCategories)
                },
                onDismiss = {
                    detailsScreenState.setShowFavoriteDialog(false)
                    viewModel.setShowAllCategories(false)
                },
                hasHiddenCategories = hasHiddenCategories,
                onShowAllCategories = { viewModel.setShowAllCategories(true) },
            )
            }

            if (showDownloadDialog && isWorkActionEnabled && content != null) {
            DownloadDialog(
                mangaList = listOf(content),
                snackbarHostState = snackbarHostState,
                onOpenDownloads = appRouter::openDownloads,
                viewModel = downloadDialogViewModel,
                onDismiss = { detailsScreenState.setShowDownloadDialog(false) },
            )
            }

            if (showReadingRecordSheet && isWorkActionEnabled && content != null) {
                val statsViewModel = if (isStatsAvailable) {
                    hiltViewModel<ContentStatsViewModel>(key = "details-reading-stats-${content.id}")
                } else {
                    null
                }
                LaunchedEffect(content.id, statsViewModel) {
                    statsViewModel?.initialize(content)
                }
                ReadingRecordSheet(
                    manga = content,
                    statsViewModel = statsViewModel,
                    snapshot = readingRecordSnapshot,
                    chapterTitle = { chapterId ->
                        content.chapters
                            ?.firstOrNull { it.id == chapterId }
                            ?.getLocalizedTitle(context.resources)
                            ?: context.getString(R.string.chapter_number, chapterId.toString())
                    },
                    progressPercent = historyInfo.percent,
                    onDismissRequest = { detailsScreenState.setShowReadingRecordSheet(false) },
                    onJumpPointClick = { point ->
                        detailsScreenState.setShowReadingRecordSheet(false)
                        appRouter.openReader(
                            org.skepsun.kototoro.core.nav.ReaderIntent.Builder(context)
                                .manga(content)
                                .state(ReaderState(point.fromChapterId, point.fromPage, point.fromScroll))
                                .build(),
                        )
                    },
                )
            }

            if (showMetadataSourceDialog) {
                val suggestions by viewModel.trackingSuggestions.collectAsStateWithLifecycle()
                val aniListTarget by viewModel.trackerProgressTargets.collectAsStateWithLifecycle()
                val aniListFeedback by viewModel.aniListSyncFeedback.collectAsStateWithLifecycle()
                val aniListImported by viewModel.trackerImportedCompletion.collectAsStateWithLifecycle()
                MetadataSourceSheet(
                    suggestedSections = if (showSuggestionResults && suggestions.best?.localContent?.id == content?.id) {
                        suggestions.sections
                    } else emptyList(),
                    onBindSuggestion = viewModel::bindSuggestedResult,
                    initialServiceId = trackingPanelServiceId,
                    currentOptions = metadataSourceOptions,
                    selectedOption = metadataSourceOptions.firstOrNull { it.isSelected },
                    searchServices = metadataSearchServices,
                    authorizedServices = authorizedTrackingServices,
                    searchQuery = metadataSearchQuery,
                    searchSections = metadataSearchSections,
                    isLoading = metadataSearchLoading,
                    hasSearched = metadataSearchHasSearched,
                    currentContent = content,
                    unavailableText = stringResource(R.string.details_metadata_binding_unavailable),
                    linkedTrackingItems = linkedTrackingItems,
                    scrobblingStatuses = arrayOf(
                        stringResource(R.string.status_planned),
                        stringResource(R.string.status_reading),
                        stringResource(R.string.status_re_reading),
                        stringResource(R.string.status_completed),
                        stringResource(R.string.status_on_hold),
                        stringResource(R.string.status_dropped),
                    ),
                    onDismissRequest = {
                        viewModel.dismissAniListSyncFeedback()
                        showSuggestionResults = false
                        detailsScreenState.setShowMetadataSourceDialog(false)
                    },
                    onSelectOption = viewModel::selectMetadataSource,
                    onRemoveOption = viewModel::removeMetadataSourceBinding,
                    onSearchQueryChange = viewModel::updateMetadataSearchQuery,
                    busy = trackingEditBusy,
                    onSearch = { service ->
                        viewModel.setMetadataSearchService(service)
                        viewModel.searchMetadataBindings()
                    },
                    onBindResult = viewModel::bindTrackingSource,
                    onOpenResult = { item ->
                        onActionClick(DetailsAction.OpenTrackingDetails(item.service, item.remoteId, item.url))
                    },
                    onSaveTracking = viewModel::saveTrackingProgress,
                    onSaveRawTracking = viewModel::saveRawTrackingProgress,
                    trackerProgressTargets = aniListTarget,
                    aniListProgressFeedback = aniListFeedback,
                    trackerImportedCompletion = aniListImported,
                    onSyncAniList = viewModel::syncAniListProgress,
                    onDismissAniListProgress = viewModel::dismissAniListSyncFeedback,
                )
            }

            if (showReadingSourceDialog && isWorkActionEnabled) {
                ReadingSourceSheet(
                    currentOptions = readingSourceOptions,
                    selectedOption = readingSourceOptions.firstOrNull { it.isSelected },
                    label = stringResource(readingSourceLabelRes),
                    searchSources = readingSearchSources,
                    searchQuery = readingSearchQuery,
                    searchSections = readingSearchSections,
                    isLoading = readingSearchLoading,
                    hasSearched = readingSearchHasSearched,
                    scopeFilterUiState = readingSearchScopeFilterUiState,
                    languagePresets = languagePresets,
                    activeLanguagePresetId = activeLanguagePresetId,
                    blacklistedTagCount = globalTagBlacklistCount,
                    onOpenGlobalTagBlacklist = appRouter::openGlobalTagBlacklist,
                    currentContent = content,
                    unavailableText = stringResource(R.string.details_reading_source_unavailable),
                    onSearchQueryChange = viewModel::updateReadingSearchQuery,
                    onSearch = viewModel::searchReadingBindings,
                    onLanguagePresetSelected = viewModel::setActiveLanguagePreset,
                    onManageLanguagePresets = appRouter::openSourcePresets,
                    onSourceTypeToggle = viewModel::toggleReadingSearchSourceType,
                    onContentKindToggle = viewModel::toggleReadingSearchContentKind,
                    onPinnedOnlyChange = viewModel::setReadingSearchPinnedOnly,
                    onHideEmptyChange = viewModel::setReadingSearchHideEmpty,
                    onTemporaryOpenResult = { candidate ->
                        appRouter.openTemporaryDetails(candidate)
                    },
                    onMigrateResult = { candidate ->
                        viewModel.switchReadingSource(candidate) {
                            detailsScreenState.setShowReadingSourceDialog(false)
                        }
                    },
                    onDismissRequest = { detailsScreenState.setShowReadingSourceDialog(false) },
                )
            }

            if (showCommentsDialog) {
                TrackingCommentsSheet(
                    threads = supplementalCommentThreads,
                    externalUrl = supplementalCommentsUrl,
                    onDismissRequest = { detailsScreenState.setShowCommentsDialog(false) },
                    onOpenExternal = { url ->
                        detailsScreenState.setShowCommentsDialog(false)
                        handleActionClick(DetailsAction.OpenWebUrl(url))
                    },
                )
            }

            if (showReviewsDialog) {
                TrackingReviewsSheet(
                    reviews = supplementalReviews,
                    externalUrl = supplementalReviewsUrl,
                    onDismissRequest = { detailsScreenState.setShowReviewsDialog(false) },
                    onOpenExternal = { url ->
                        detailsScreenState.setShowReviewsDialog(false)
                        handleActionClick(DetailsAction.OpenWebUrl(url))
                    },
                )
            }

            selectedSupplementalRelationItem?.let { item ->
                TrackingRelationItemSheet(
                    item = item,
                    onDismissRequest = { detailsScreenState.setSelectedSupplementalRelationItem(null) },
                    onOpenExternal = { url ->
                        detailsScreenState.setSelectedSupplementalRelationItem(null)
                        handleActionClick(DetailsAction.OpenWebUrl(url))
                    },
                )
            }
        }
    }
}

/** Reuse the progressive effect until the scroll or drag changes its radius by a physical pixel. */
@Composable
private fun BoxScope.DetailsTopEdgeBlur(
    backdrop: Backdrop,
    height: Dp,
    radius: Dp,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val currentRadius by remember(density, radius, progress) {
        derivedStateOf {
            with(density) { (radius.toPx() * progress()).roundToInt().toDp().coerceAtMost(radius) }
        }
    }
    if (currentRadius > 0.dp) {
        ImmersiveEdgeBlur(
            backdrop = backdrop,
            edge = ImmersiveEdge.TOP,
            height = height,
            radius = currentRadius,
            modifier = modifier,
        )
    }
}
