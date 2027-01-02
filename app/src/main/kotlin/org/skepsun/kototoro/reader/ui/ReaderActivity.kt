package org.skepsun.kototoro.reader.ui

import org.skepsun.kototoro.core.logs.DiagnosticEvent
import org.skepsun.kototoro.core.logs.appDiagnostics
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.local.data.LocalPdfPages
import org.skepsun.kototoro.core.prefs.isLight
import android.app.assist.AssistContent
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.exceptions.resolve.SnackbarErrorObserver
import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.lnreader.LNReaderContentRepository
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.util.ext.getParcelableExtraCompat
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.core.nav.router
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.prefs.SourceSettings
import org.skepsun.kototoro.core.util.ext.findCloudFlareException
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.getFileDisplayName
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.resolveUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.observeUiPresentationConfig
import org.skepsun.kototoro.core.ui.util.SystemUiController
import org.skepsun.kototoro.core.ui.util.MenuInvalidator
import org.skepsun.kototoro.core.util.IdlingDetector
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.core.util.ext.isAnimationsEnabled
import org.skepsun.kototoro.core.util.ext.observe
import org.skepsun.kototoro.core.util.ext.observeEvent
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.util.ext.postDelayed
import org.skepsun.kototoro.core.util.ext.performConfirmHapticFeedback
import org.skepsun.kototoro.core.util.ext.performSegmentHapticFeedback
import org.skepsun.kototoro.core.util.ext.toUriOrNull
import org.skepsun.kototoro.core.util.ext.zipWithPrevious
import org.skepsun.kototoro.details.ui.compose.ChaptersPagesTabsContent
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_BOOKMARKS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_CHAPTERS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_PAGES
import org.skepsun.kototoro.details.ui.pager.bookmarks.BookmarksViewModel
import org.skepsun.kototoro.details.ui.pager.pages.PagesViewModel
import org.skepsun.kototoro.mihon.MihonMangaRepository
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.reader.data.TapGridSettings
import org.skepsun.kototoro.reader.domain.ReaderSuperResolutionManager
import org.skepsun.kototoro.reader.domain.TapGridArea
import org.skepsun.kototoro.reader.domain.resolveChapterBrowserUrl
import org.skepsun.kototoro.reader.translate.ui.GlossaryBook
import org.skepsun.kototoro.reader.ui.config.ImageServerDelegate
import org.skepsun.kototoro.reader.translate.domain.SmartZoomTextModel
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderController
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderChromeCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsCallbacks
import org.skepsun.kototoro.reader.ui.compose.ReaderChapterPanelCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsState
import org.skepsun.kototoro.reader.ui.compose.ReaderAutoScrollCallbacks
import org.skepsun.kototoro.reader.ui.compose.ReaderMenuDestination
import org.skepsun.kototoro.reader.ui.compose.ReaderSettingsTab
import org.skepsun.kototoro.reader.ui.compose.DefaultComposeReaderImagePipeline
import org.skepsun.kototoro.reader.domain.TranslationLayerState
import org.skepsun.kototoro.reader.translate.compose.RemoteTranslationConsentDialog
import org.skepsun.kototoro.reader.translate.domain.PendingRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.domain.RemoteTranslationConsentDecision
import org.skepsun.kototoro.reader.translate.domain.evaluateRemoteTranslationConsent
import org.skepsun.kototoro.reader.translate.domain.isAutoReaderTranslationLanguage
import org.skepsun.kototoro.reader.ui.eink.EInkPageIdentity
import org.skepsun.kototoro.reader.ui.eink.EInkRefreshPolicy
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderUiState
import org.skepsun.kototoro.space.domain.SpaceProgressFlusher
import org.skepsun.kototoro.space.domain.SpaceSwitchAvailability
import org.skepsun.kototoro.space.domain.SpaceSwitchOrigin
import org.skepsun.kototoro.space.ui.SpaceSwitcherDelegate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.math.roundToInt

@AndroidEntryPoint
class ReaderActivity :
    BaseComposeActivity(),
    ReaderControlDelegate.OnInteractionListener,
    ReaderNavigationCallback,
    IdlingDetector.Callback,
    ReaderErrorHost {

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var tapGridSettings: TapGridSettings

    @Inject
    lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

    @Inject
    lateinit var scrollTimerFactory: ScrollTimer.Factory

    @Inject
    lateinit var screenOrientationHelper: ScreenOrientationHelper

    @Inject
    lateinit var spaceSwitcherDelegate: SpaceSwitcherDelegate

    @Inject
    lateinit var composeReaderImagePipeline: DefaultComposeReaderImagePipeline

    @Inject
    lateinit var mangaRepositoryFactory: ContentRepository.Factory

    @Inject
    lateinit var contentDataRepository: ContentDataRepository

    @Inject
    lateinit var smartZoomModel: SmartZoomTextModel

    @Inject
    lateinit var superResolutionManager: ReaderSuperResolutionManager

    private val idlingDetector = IdlingDetector(TimeUnit.SECONDS.toMillis(10), this)

    private val viewModel: ReaderViewModel by viewModels()
    private val pagesViewModel: PagesViewModel by viewModels()
    private val bookmarksViewModel: BookmarksViewModel by viewModels()

    override val readerMode: ReaderMode?
        get() = if (::composeReaderController.isInitialized) composeReaderController.readerMode else null

    override val isTvPresentation: Boolean
        get() = tvPresentationEnabled

    override val isReaderControlsVisible: Boolean
        get() = if (::composeReaderController.isInitialized) composeReaderController.isChromeVisible else areControlsVisible

    /**
     * Whether the chrome is on screen right now. The Compose reader starts with its chrome hidden while
     * [areControlsVisible] starts true, so toggling off the legacy flag swallowed the first remote press.
     */
    private val isChromeOnScreen: Boolean
        get() = if (::composeReaderController.isInitialized) {
            composeReaderController.isChromeControlsVisible
        } else {
            areControlsVisible
        }

    private lateinit var scrollTimer: ScrollTimer
    private lateinit var pageSaveHelper: PageSaveHelper
    private lateinit var controlDelegate: ReaderControlDelegate
    private lateinit var composeReaderController: ComposeReaderController
    private lateinit var systemUiController: SystemUiController
    private val hideUiRunnable = Runnable {
        if (!::composeReaderController.isInitialized ||
            (!composeReaderController.isOptionsVisible && !composeReaderController.isChaptersVisible)
        ) {
            setUiIsVisible(false)
        }
    }
    private val eInkRefreshPolicy = EInkRefreshPolicy()
    private var currentTranslationLayerState: TranslationLayerState = TranslationLayerState.IDLE
    private var lastMangaTranslationProgress: ReaderViewModel.ChapterTranslationProgress? = null
    private var lastMangaTranslationToastAtMs: Long = 0L
    private var translationShortcutVisibleForSession = false
    private var enableTranslationAfterSetup = false
    private var progressSeek: ReaderProgressSeek? = null
    private var areControlsVisible = true
    private var areControlsRestored = false
    private var namesFound = 0
    private var tvPresentationEnabled = false
    private var loadingError by mutableStateOf<Throwable?>(null)
    private var pendingIncognitoDialog by mutableStateOf<IncognitoDialogState?>(null)
    private var pendingRemoteTranslationConsent by mutableStateOf<PendingRemoteTranslationConsent?>(null)

    // Tracks whether the foldable device is in an unfolded state (half-opened or flat)
    private var isFoldUnfolded: Boolean = false
    private var isDoubleReaderMode: Boolean = false

    private fun resetTranslationSession() {
        settings.isReaderTranslationEnabled = false
        settings.isReaderTranslationShowTranslated = false
    }

    override fun showReaderErrorDetails(error: Throwable, url: String?) {
        exceptionResolver.showErrorDetails(error, url)
    }

    override fun resolveReaderError(error: Throwable, retry: () -> Unit) {
        lifecycleScope.launch {
            if (ExceptionResolver.canResolve(error)) exceptionResolver.resolve(error)
            retry()
        }
    }

    override fun getReaderErrorActionStringId(error: Throwable): Int {
        return exceptionResolver.getResolveStringId(error)
    }

    private fun dismissLoadingError() {
        loadingError = null
        if (viewModel.content.value.pages.isEmpty()) {
            dispatchNavigateUp()
        }
    }

    private fun resolveLoadingError(error: Throwable) {
        lifecycleScope.launch {
            val resolved = exceptionResolver.resolve(error, tryAutoResolve = false)
            loadingError = null
            if (resolved) {
                viewModel.reload()
            } else if (viewModel.content.value.pages.isEmpty()) {
                dispatchNavigateUp()
            }
        }
    }

    private fun checkAndRedirectMedia(intent: Intent): Boolean {
        val parcelable = intent.getParcelableExtraCompat<ParcelableContent>(AppRouter.KEY_MANGA)
        var manga: Content? = parcelable?.manga
        if (manga == null) {
            val contentIntent = ContentIntent(intent)
            val mangaId = contentIntent.mangaId
            if (mangaId != ContentIntent.ID_NONE) {
                manga = runBlocking(Dispatchers.IO) {
                    contentDataRepository.findDisplayContentById(mangaId, withChapters = false)
                        ?: contentDataRepository.findContentById(mangaId, withChapters = false)
                }
            }
        }
        if (manga != null) {
            val source = manga.source.unwrap()
            val contentType = when {
                manga.looksLikeLocalVideoContent() -> ContentType.VIDEO
                org.skepsun.kototoro.core.model.isLikelyLocalNovelContent(manga) -> ContentType.NOVEL
                else -> source.getContentType()
            }
            if (contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL ||
                contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
            ) {
                val state = intent.getParcelableExtraCompat<ReaderState>(ReaderIntent.EXTRA_STATE)
                AppRouter(this).openReader(
                    ReaderIntent.Builder(this)
                        .manga(manga)
                        .state(state)
                        .build(),
                )
                finish()
                return true
            }
        }
        return false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appDiagnostics.record(DiagnosticEvent.COMIC_READER_OPEN)
        tvPresentationEnabled = resolveUiPresentationConfig(this, settings).isTv
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                observeUiPresentationConfig(this@ReaderActivity, settings).collect { tvPresentationEnabled = it.isTv }
            }
        }
        remindToTakeReadingBreaks(settings)
        if (checkAndRedirectMedia(intent)) {
            return
        }
        if (savedInstanceState == null) {
            resetTranslationSession()
        } else {
            translationShortcutVisibleForSession = savedInstanceState.getBoolean(
                STATE_TRANSLATION_SHORTCUT_VISIBLE,
            )
            enableTranslationAfterSetup = savedInstanceState.getBoolean(
                STATE_ENABLE_TRANSLATION_AFTER_SETUP,
            )
        }
        composeReaderController = ComposeReaderController(
            lifecycleOwner = this,
            viewModel = viewModel,
            imagePipeline = composeReaderImagePipeline,
            errorHost = this,
            initialEInkModeEnabled = settings.isEInkModeEnabled,
            smartZoomModel = smartZoomModel,
            chaptersPanelContent = { selectedTabId, panelState, onSelectionStateChange, dragModifier ->
                ChaptersPagesTabsContent(
                    viewModel = viewModel,
                    pagesViewModel = pagesViewModel,
                    bookmarksViewModel = bookmarksViewModel,
                    settings = settings,
                    appRouter = router,
                    pageSaveHelper = pageSaveHelper,
                    selectedTabId = selectedTabId,
                    showTabStrip = false,
                    isSheetFullyExpanded = true,
                    isChapterListScrollEnabled = true,
                    chapterQuery = panelState.searchQuery,
                    isChapterSearchVisible = panelState.searchVisible,
                    onChapterQueryChange = { query -> viewModel.performChapterSearch(query) },
                    onChapterSelectionStateChange = onSelectionStateChange,
                    onSelectedTabIdChange = composeReaderController::selectChaptersTab,
                    dragModifier = dragModifier,
                )
            },
            chromeCallbacks = ComposeReaderChromeCallbacks(
                onNavigateBack = { dispatchNavigateUp() },
                actions = ReaderActionsCallbacks(
                    onPreviousChapter = { switchChapterBy(-1) },
                    onNextChapter = { switchChapterBy(1) },
                    onSavePage = ::onSavePageClick,
                    onSavePageLongClick = ::onSavePageLongClick,
                    onCropSave = ::onCropSaveClick,
                    onCropNote = ::onCropNoteClick,
                    onTimer = ::onScrollTimerClick,
                    onPages = {
                        if (!onPagesButtonClick()) composeReaderController.toggleChapters()
                    },
                    onPagesLongClick = ::onPagesButtonLongClick,
                    onScreenRotation = ::toggleScreenOrientation,
                    onBookmark = ::onBookmarkClick,
                    onBookmarkLongClick = {
                        composeReaderController.toggleChapters(DETAILS_TAB_BOOKMARKS)
                    },
                    onDownload = ::onDownloadClick,
                    onTranslate = ::onTranslateClick,
                    onTranslateLongClick = { onTranslateLongClick() },
                    onOptions = {
                        if (!composeReaderController.closeOptions()) openMenu()
                    },
                    onOptionsLongClick = {
                        // Pure has no reader settings page; its reading options are the menu itself.
                        if (EditionProfile.isPure) openMenu() else router.openReaderSettings()
                    },
                    onSliderValueChangeStarted = {
                        val origin = composeReaderController.getCurrentState()?.takeIf { it.page >= 0 }
                            ?: viewModel.getCurrentState()
                        progressSeek = origin?.let { ReaderProgressSeek(it, viewModel.content.value.pages) }
                    },
                    onSliderValueChanged = { value ->
                        progressSeek?.let { seek ->
                            val page = value.roundToInt()
                            if (page != seek.target) window.decorView.performSegmentHapticFeedback()
                            seek.target = page
                        }
                    },
                    onLiveSeek = { seekFromProgress(it, commit = false) },
                    onSliderValueChangeFinished = {
                        progressSeek?.let { seekFromProgress(it.target, commit = true) }
                        progressSeek = null
                    },
                    sliderPreview = { index ->
                        val chapter = viewModel.getCurrentState()?.chapterId
                        val page = viewModel.content.value.pages.firstOrNull {
                            it.chapterId == chapter && it.index == index && !it.isChapterBreak
                        }
                        ReaderSliderPagePreview(page, composeReaderImagePipeline)
                    },
                ),
                autoScroll = ReaderAutoScrollCallbacks(
                    onOpen = {
                        setUiIsVisible(true)
                        composeReaderController.showAutoScroll()
                    },
                    onClose = { composeReaderController.updateAutoScroll { copy(visible = false) } },
                    onActiveChanged = {
                        scrollTimer.setActive(it)
                        composeReaderController.updateAutoScroll { copy(active = it) }
                    },
                    onPausedChanged = {
                        scrollTimer.setManuallyPaused(it)
                        composeReaderController.updateAutoScroll { copy(manuallyPaused = it) }
                    },
                    onSpeedChanged = {
                        settings.readerAutoscrollSpeed = it
                        composeReaderController.updateAutoScroll { copy(speed = it) }
                    },
                    onFabChanged = {
                        settings.isReaderAutoscrollFabVisible = it
                        composeReaderController.updateAutoScroll { copy(fabVisible = it) }
                    },
                    onPauseOnUiChanged = {
                        settings.isReaderAutoscrollPauseOnUi = it
                        composeReaderController.updateAutoScroll { copy(pauseOnUi = it) }
                    },
                ),
                onAutoReaderMode = {
                    viewModel.saveCurrentState(composeReaderController.getCurrentState())
                    viewModel.detectModeAgain()
                },
                options = ComposeReaderOptionsCallbacks(
                    onModeChanged = { mode ->
                        composeReaderController.updateOptions {
                            copy(
                                mode = mode,
                                cropPages = settings.isPagesCropEnabled(mode),
                            )
                        }
                        onReaderModeChanged(mode)
                    },
                    onAnimationChanged = { animation ->
                        settings.readerAnimation = animation
                        composeReaderController.updateOptions { copy(animation = animation) }
                    },
                    onContinuousHorizontalReversedChanged = { reversed ->
                        settings.isContinuousHorizontalReversed = reversed
                        composeReaderController.updateOptions { copy(continuousHorizontalReversed = reversed) }
                    },
                    onChaptersReversedChanged = { reversed ->
                        viewModel.setChapterOrderReversed(reversed)
                        composeReaderController.updateOptions { copy(chaptersReversed = reversed) }
                    },
                    onWebtoonSceneReaderChanged = { enabled ->
                        settings.isExperimentalSceneReaderEnabled = enabled
                        composeReaderController.updateOptions { copy(webtoonSceneReader = enabled) }
                    },
                    onPagedSceneReaderChanged = { enabled ->
                        settings.isExperimentalPagedSceneReaderEnabled = enabled
                        composeReaderController.updateOptions { copy(pagedSceneReader = enabled) }
                    },
                    onZoomModeChanged = { zoomMode ->
                        settings.zoomMode = zoomMode
                        composeReaderController.updateOptions { copy(zoomMode = zoomMode) }
                    },
                    onPanBeforePageTurnChanged = { enabled ->
                        settings.isReaderPanBeforePageTurnEnabled = enabled
                        composeReaderController.updateOptions { copy(panBeforePageTurn = enabled) }
                    },
                    onDoublePageChanged = { enabled ->
                        settings.isReaderDoubleOnLandscape = enabled
                        composeReaderController.updateOptions { copy(doublePage = enabled) }
                        onDoubleModeChanged(enabled)
                    },
                    onDoublePageFoldableChanged = { enabled ->
                        settings.isReaderDoubleOnFoldable = enabled
                        composeReaderController.updateOptions { copy(doublePageFoldable = enabled) }
                        onDoubleModeChanged(settings.isReaderDoubleOnLandscape)
                    },
                    onBubbleDictionaryChanged = { enabled ->
                        settings.isReaderBubbleDictionaryEnabled = enabled
                        composeReaderController.updateOptions { copy(bubbleDictionary = enabled) }
                    },
                    onSmartZoomChanged = { enabled ->
                        settings.isReaderSmartZoomEnabled = enabled
                        composeReaderController.updateOptions { copy(smartZoom = enabled) }
                    },
                    onDoublePageCoverChanged = { enabled ->
                        settings.isReaderDoubleCoverPage = enabled
                        composeReaderController.updateOptions { copy(doublePageCover = enabled) }
                    },
                    onSplitPagesChanged = { enabled ->
                        settings.isReaderSplitPagesEnabled = enabled
                        composeReaderController.updateOptions { copy(splitPages = enabled) }
                        onSplitModeChanged(enabled)
                    },
                    onFullscreenChanged = { enabled ->
                        settings.isReaderFullscreenEnabled = enabled
                        composeReaderController.updateOptions { copy(fullscreen = enabled) }
                        setUiIsVisible(areControlsVisible)
                    },
                    onCropPagesChanged = { enabled ->
                        settings.setPagesCropEnabled(composeReaderController.readerMode, enabled)
                        composeReaderController.updateOptions { copy(cropPages = enabled) }
                    },
                    onOptimizationChanged = { enabled ->
                        settings.isReaderOptimizationEnabled = enabled
                        composeReaderController.updateOptions { copy(optimization = enabled) }
                    },
                    onPreloadReductionChanged = { enabled ->
                        settings.isReaderPreloadReductionEnabled = enabled
                        composeReaderController.updateOptions { copy(preloadReduction = enabled) }
                    },
                    onChapterTitleAtBottomChanged = { enabled ->
                        settings.isReaderChapterTitleAtBottom = enabled
                        composeReaderController.updateOptions { copy(chapterTitleAtBottom = enabled) }
                    },
                    onHideMenuBlurChanged = { settings.isReaderMenuBlurHidden = it },
                    onSuperResolutionChanged = { enabled ->
                        settings.isReaderSuperResolutionEnabled = enabled
                        composeReaderController.updateOptions { copy(superResolution = enabled) }
                        viewModel.reload()
                        composeReaderController.refreshAppearancePreview()
                    },
                    onBackgroundChanged = { background ->
                        settings.readerBackground = background
                        composeReaderController.updateOptions { copy(background = background) }
                    },
                    onImageServerChanged = ::updateImageServer,
                    onSavePage = ::onSavePageClick,
                    onCropNote = ::onCropNoteClick,
                    onPreviousChapter = { switchChapterBy(-1) },
                    onNextChapter = { switchChapterBy(1) },
                    onPages = { composeReaderController.toggleChapters() },
                    onBookmark = ::onBookmarkClick,
                    onDownload = ::onDownloadClick,
                    onRotate = ::toggleScreenOrientation,
                    onAutoScroll = { onScrollTimerClick(false) },
                    onTranslation = ::onTranslateClick,
                    onOpenSettings = router::openReaderSettings,
                    onColorFilterChanged = { colorFilter ->
                        composeReaderController.updateOptions { copy(colorFilter = colorFilter) }
                    },
                    onComparisonModeChanged = { mode ->
                        settings.readerComparisonMode = mode
                        composeReaderController.updateOptions { copy(comparisonMode = mode) }
                    },
                    onUpsamplingModeChanged = { mode ->
                        settings.readerUpsamplingMode = mode
                        composeReaderController.updateOptions { copy(upsamplingMode = mode) }
                    },
                    onDownsamplingModeChanged = { mode ->
                        settings.readerDownsamplingMode = mode
                        composeReaderController.updateOptions { copy(downsamplingMode = mode) }
                    },
                    onSaveColorFilterForManga = { colorFilter ->
                        val manga = viewModel.getContentOrNull()
                        if (manga != null) {
                            lifecycleScope.launch {
                                contentDataRepository.saveColorFilter(manga, colorFilter)
                                viewModel.reload()
                            }
                        }
                    },
                    onSaveColorFilterGlobally = { colorFilter ->
                        lifecycleScope.launch {
                            settings.readerColorFilter = colorFilter
                            contentDataRepository.resetColorFilters()
                            viewModel.reload()
                        }
                    },
                    onOpenBrowser = ::openCurrentChapterInBrowser,
                    onTranslationSettings = router::openTranslationSettings,
                    onTranslationShowTranslatedChanged = { enabled ->
                        if (!settings.isReaderTranslationEnabled && enabled) {
                            toggleTranslationLayer()
                        } else {
                            settings.isReaderTranslationShowTranslated = enabled
                            composeReaderController.updateOptions { copy(translationShowTranslated = enabled) }
                            updateTranslationToggleButton()
                        }
                    },
                    onTranslationOcrModeChanged = { mode ->
                        settings.readerTranslationOcrMode = mode
                        composeReaderController.updateOptions { copy(translationOcrMode = mode) }
                    },
                    onTranslationLanguageActions = ::showTranslationLanguageQuickActions,
                    onRetranslatePage = { runRetranslation(viewModel::retranslateCurrent) },
                    onRetryFailedTranslations = {
                        runRetranslation(viewModel::retranslateFailedInCurrentChapter)
                    },
                    onRetranslateChapter = { runRetranslation(viewModel::retranslateCurrentChapter) },
                ),
                chapterPanel = ReaderChapterPanelCallbacks(
                    onTabSelected = { tabId -> composeReaderController.selectChaptersTab(tabId) },
                    onSearchToggle = { composeReaderController.toggleChapterSearch() },
                    onSearchQueryChange = { query -> viewModel.performChapterSearch(query) },
                    onToggleChaptersReversed = {
                    viewModel.setChaptersReversed(!viewModel.isChaptersReversed.value)
                },
                    onToggleChaptersGrid = {
                    viewModel.setChaptersInGridView(!viewModel.isChaptersInGridView.value)
                },
                    onToggleHideReadChapters = {
                    viewModel.setHideReadChapters(!viewModel.isHideReadChapters.value)
                },
                    onToggleMergeRepeatedChapters = {
                    viewModel.setMergeRepeatedChapters(!viewModel.isMergeRepeatedChapters.value)
                },
                    onToggleDownloadedOnly = {
                    viewModel.isDownloadedOnly.value = !viewModel.isDownloadedOnly.value
                    },
                ),
                onReaderInteraction = { scrollTimer.onUserInteraction() },
                onGridTap = { area ->
                    if (composeReaderController.closeChrome()) {
                        setUiIsVisible(false)
                    } else {
                        onGridTouch(area)
                    }
                },
                onGridLongTap = ::onGridLongTouch,
                onBackPressed = ::onReaderBackPressed,
                onPrimaryDestination = { destination ->
                    when (destination) {
                        org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.NAVIGATION -> {
                            if (!onPagesButtonClick()) composeReaderController.toggleChapters()
                        }
                        org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.DISPLAY -> openMenu()
                        org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.TOOLS -> composeReaderController.showTools()
                        org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.TRANSLATION -> onTranslateClick()
                        org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.CHAPTERS_PANEL -> {
                            composeReaderController.toggleChapters()
                        }
                    }
                },
                onPrimaryDestinationLongPress = { destination ->
                    if (destination == org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.TRANSLATION) {
                        onTranslateLongClick()
                    }
                },
            ),
        )
        composeReaderController.updateActions {
            copy(
                controls = settings.readerControls,
                pagesMode = settings.defaultDetailsTab == DETAILS_TAB_PAGES,
                translateRequestedVisible = viewModel.shouldShowTranslationToggle(),
                translateContextualVisible = translationShortcutVisibleForSession,
            )
        }
        viewModel.readerControls
            .onEach { controls -> composeReaderController.updateActions { copy(controls = controls) } }
            .launchIn(lifecycleScope)
        viewModel.chapterQuery
            .onEach { query -> composeReaderController.updateChapterPanel { copy(searchQuery = query) } }
            .launchIn(lifecycleScope)
        viewModel.emptyReason
            .onEach { reason -> composeReaderController.updateChapterPanel { copy(searchEnabled = reason == null) } }
            .launchIn(lifecycleScope)
        viewModel.isChaptersReversed
            .onEach { value -> composeReaderController.updateChapterPanel { copy(chaptersReversed = value) } }
            .launchIn(lifecycleScope)
        viewModel.isChaptersInGridView
            .onEach { value -> composeReaderController.updateChapterPanel { copy(chaptersInGridView = value) } }
            .launchIn(lifecycleScope)
        viewModel.isHideReadChapters
            .onEach { value -> composeReaderController.updateChapterPanel { copy(hideReadChapters = value) } }
            .launchIn(lifecycleScope)
        viewModel.isMergeRepeatedChapters
            .onEach { value -> composeReaderController.updateChapterPanel { copy(mergeRepeatedChapters = value) } }
            .launchIn(lifecycleScope)
        viewModel.showMergeRepeatedChapters
            .onEach { value -> composeReaderController.updateChapterPanel { copy(showMergeRepeatedChapters = value) } }
            .launchIn(lifecycleScope)
        viewModel.isDownloadedOnly
            .onEach { value -> composeReaderController.updateChapterPanel { copy(downloadedOnly = value) } }
            .launchIn(lifecycleScope)
        viewModel.mangaDetails
            .onEach { details ->
                composeReaderController.updateChapterPanel {
                    copy(downloadedFilterVisible = details?.local != null)
                }
            }
            .launchIn(lifecycleScope)
        composeReaderController.updateAutoScroll {
            copy(
                speed = settings.readerAutoscrollSpeed,
                fabVisible = settings.isReaderAutoscrollFabVisible,
                pauseOnUi = settings.isReaderAutoscrollPauseOnUi,
            )
        }
        composeReaderController.setChromeEnabled(true)
        systemUiController = SystemUiController(window)
        systemUiController.setSystemUiVisible(true)
        scrollTimer = scrollTimerFactory.create(resources, this, this)
        pageSaveHelper = pageSaveHelperFactory.create(this)
        controlDelegate = ReaderControlDelegate(resources, settings, tapGridSettings, this)
        spaceSwitcherDelegate.bind(
            activity = this,
            snackbarAnchor = window.decorView,
            origin = SpaceSwitchOrigin.READER,
            availabilityProvider = { SpaceSwitchAvailability.SAVE_AND_SWITCH },
            progressFlusher = SpaceProgressFlusher {
                viewModel.flushForSpaceSwitch(composeReaderController.getCurrentState())
            },
        )
        spaceSwitcherDelegate.setControlsVisible(areControlsVisible)
        setComposeContent {
            val presentationConfig = LocalUiPresentationConfig.current
            val showFloatingControlLabels by settings.observeAsState(AppSettings.KEY_READER_CONTROL_LABELS) {
                isReaderControlLabelsEnabled
            }
            Box(modifier = Modifier.fillMaxSize()) {
                composeReaderController.Content(
                    showFloatingControlLabels = showFloatingControlLabels || presentationConfig.isTv,
                )
                spaceSwitcherDelegate.Fab(
                    modifier = Modifier.fillMaxSize(),
                )
                loadingError?.let { error ->
                    ReaderLoadingErrorDialog(
                        message = error.getDisplayMessage(resources),
                        resolveActionStringId = exceptionResolver.getResolveStringId(error),
                        onDismiss = ::dismissLoadingError,
                        onResolve = { resolveLoadingError(error) },
                    )
                }
                pendingIncognitoDialog?.let { dialog ->
                    IncognitoModeDialog(
                        dontAskAgain = dialog.dontAskAgain,
                        onDismissRequest = ::dismissIncognitoModeDialog,
                        onDontAskAgainChange = { checked ->
                            pendingIncognitoDialog = dialog.copy(dontAskAgain = checked)
                        },
                        onIncognitoModeSelected = { consumeIncognitoMode(true) },
                        onDisabledSelected = { consumeIncognitoMode(false) },
                    )
                }
                pendingRemoteTranslationConsent?.let { pending ->
                    RemoteTranslationConsentDialog(
                        request = pending.request,
                        onConfirm = {
                            settings.recordRemoteTranslationConsent(pending.request.consentKey)
                            pendingRemoteTranslationConsent = null
                            pending.onConfirm()
                        },
                        onDismiss = {
                            pendingRemoteTranslationConsent = null
                            pending.onDismiss()
                        },
                    )
                }
                spaceSwitcherDelegate.Overlays()
            }
        }
        idlingDetector.bindToLifecycle(this)
        screenOrientationHelper.applySettings()
        viewModel.isBookmarkAdded.observe(this) {
            composeReaderController.updateActions { copy(bookmarkAdded = it) }
        }
        scrollTimer.isActive.observe(this) {
            composeReaderController.updateActions { copy(timerActive = it) }
            composeReaderController.updateAutoScroll { copy(active = it) }
        }
        scrollTimer.isManuallyPaused.observe(this) {
            composeReaderController.updateAutoScroll { copy(manuallyPaused = it) }
        }
        viewModel.onLoadingError.observeEvent(this) { error ->
            val cf = error.findCloudFlareException()
            val source = cf?.source
            val autoDisabled = source != null && SourceSettings(this@ReaderActivity, source).isCaptchaAutoResolveDisabled
            if (cf is CloudFlareProtectedException && !autoDisabled) {
                val resolved = exceptionResolver.resolve(cf, tryAutoResolve = true)
                if (resolved) {
                    viewModel.reload()
                } else {
                    loadingError = error
                }
            } else {
                loadingError = error
            }
        }
        val errorSnackbar = SnackbarErrorObserver(
            host = window.decorView,
            resolver = exceptionResolver,
            onResolved = null,
        )
        viewModel.onError.observeEvent(this) { error ->
            val cf = error.findCloudFlareException()
            val source = cf?.source
            val autoDisabled = source != null &&
                SourceSettings(this@ReaderActivity, source).isCaptchaAutoResolveDisabled
            if (cf is CloudFlareProtectedException && !autoDisabled) {
                val resolved = exceptionResolver.resolve(cf, tryAutoResolve = true)
                if (resolved) {
                    viewModel.reload()
                } else {
                    errorSnackbar.emit(error)
                }
            } else {
                errorSnackbar.emit(error)
            }
        }
        viewModel.onRedirectToReader.observeEvent(this) { manga ->
            val state = intent.getParcelableExtraCompat<ReaderState>(ReaderIntent.EXTRA_STATE)
            AppRouter(this).openReader(
                ReaderIntent.Builder(this)
                    .manga(manga)
                    .state(state)
                    .build(),
            )
            finish()
        }
        viewModel.readerMode.observe(this, Lifecycle.State.STARTED, this::onInitReader)
        viewModel.onPageSaved.observeEvent(this) { pages ->
            val message = when (pages.size) {
                0 -> R.string.nothing_found
                1 -> R.string.page_saved
                else -> R.string.pages_saved
            }
            val page = pages.singleOrNull()
            val copied = viewModel.lastCopiedPageTask
            lifecycleScope.launch {
                val savedName = page?.let {
                    withContext(Dispatchers.IO) { contentResolver.getFileDisplayName(it) }
                }
                composeReaderController.showMessage(
                    text = getString(message),
                    savedFileName = savedName?.takeIf { it.isNotBlank() },
                    actionLabel = page?.let { getString(R.string.share) },
                    onAction = page?.let { uri -> { ShareHelper(this@ReaderActivity).shareImage(uri) } },
                    // A page copied as is can still be cropped and saved again.
                    secondaryActionLabel = copied?.let { getString(R.string.crop_and_replace_page) },
                    onSecondaryAction = copied?.let { (task, saved) ->
                        {
                            confirmCropAndSave(R.string.crop_and_replace_page, R.string.crop_and_replace_page_message) {
                                viewModel.cropAndSavePage(pageSaveHelper, task, saved)
                            }
                        }
                    },
                )
            }
        }
        viewModel.uiState.zipWithPrevious().observe(this, this::onUiStateChanged)
        combine(
            viewModel.isLoading,
            viewModel.content.map { it.pages.isNotEmpty() }.distinctUntilChanged(),
            ::Pair,
        ).flowOn(Dispatchers.Default)
            .observe(this, this::onLoadingStateChanged)
        viewModel.isKeepScreenOnEnabled.observe(this, this::setKeepScreenOn)
        viewModel.isInfoBarTransparent.observe(this) {
            composeReaderController.updateInfoBar { copy(drawBackground = !it) }
        }
        viewModel.infoBarLayout.observe(this) {
            composeReaderController.updateInfoBar { copy(layout = it) }
        }
        viewModel.isInfoBarCutoutAvoidanceEnabled.observe(this) {
            composeReaderController.updateInfoBar { copy(avoidDisplayCutout = it) }
        }
        viewModel.isInfoBarEnabled.observe(this, ::onReaderBarChanged)
        viewModel.isBookmarkAdded.observe(this, MenuInvalidator(this))
        viewModel.onAskNsfwIncognito.observeEvent(this) { askForIncognitoMode() }
        viewModel.onGlossaryFilled.observeEvent(this) { count ->
            composeReaderController.showMessage(getString(R.string.book_glossary_auto_added, count), TOAST_DURATION)
        }
        viewModel.onNamesFound.observeEvent(this, ::showNamesFound)
        viewModel.onShowToast.observeEvent(this) { msgId ->
            if (msgId == R.string.bookmark_added || msgId == R.string.bookmark_removed) {
                window.decorView.performConfirmHapticFeedback()
            }
            composeReaderController.showMessage(getString(msgId), TOAST_DURATION)
        }
        viewModel.readerSettingsProducer.observe(this) {
            composeReaderController.updateInfoBar {
                copy(darkContent = it.background.isLight(this@ReaderActivity))
            }
        }
        viewModel.isZoomControlsEnabled.observe(this) {
            composeReaderController.setZoomVisible(it)
        }
        // Apply changes once on return from settings, without translating intermediate provider edits.
        var previousRecipe: String? = null
        viewModel.readerSettingsProducer.observe(this, Lifecycle.State.STARTED) { reader ->
            val recipe = if (reader.isTranslationEnabled) reader.translationContentSignature() else null
            if (previousRecipe != null && previousRecipe != recipe) {
                viewModel.cancelTranslationTasks()
                if (recipe != null) viewModel.refreshTranslationDisplay()
            }
            previousRecipe = recipe
        }
        settings.observeAsFlow(AppSettings.KEY_READER_TRANSLATION_ENABLED) {
            isReaderTranslationEnabled
        }.onEach { enabled ->
            if (enabled) {
                translationShortcutVisibleForSession = true
            }
            composeReaderController.updateOptions {
                copy(translationEnabled = enabled)
            }
            composeReaderController.updateActions {
                copy(translateContextualVisible = translationShortcutVisibleForSession)
            }
            updateTranslationToggleButton()
            invalidateOptionsMenu()
            viewModel.refreshTranslationDisplay()
        }.launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_READER_TRANSLATION_SHOW_TRANSLATED) {
            isReaderTranslationShowTranslated
        }.onEach { enabled ->
            composeReaderController.updateOptions {
                copy(translationShowTranslated = enabled)
            }
            updateTranslationToggleButton()
            viewModel.refreshTranslationDisplay()
        }.launchIn(lifecycleScope)
        // Chapters that the chapter list translated in the background open translated: the layers are
        // already on disk, so demanding a tap on the translate button only hid a finished result.
        combine(
            viewModel.uiState.map { it?.chapter?.id },
            viewModel.translatedChapterIds,
        ) { chapterId, translatedIds -> chapterId != null && chapterId in translatedIds }
            .distinctUntilChanged()
            .onEach { isTranslatedChapter ->
                if (!EditionProfile.isPure && isTranslatedChapter && !settings.isReaderTranslationEnabled) {
                    settings.isReaderTranslationShowTranslated = true
                    settings.isReaderTranslationEnabled = true
                }
            }
            .launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_EINK_MODE) { isEInkModeEnabled }
            .onEach { enabled ->
                if (!enabled) eInkRefreshPolicy.reset()
                composeReaderController.setEInkModeEnabled(enabled)
            }
            .launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_EINK_REFRESH) { isEInkRefreshEnabled }
            .onEach { enabled ->
                if (!enabled) {
                    eInkRefreshPolicy.reset()
                    composeReaderController.clearEInkRefresh()
                }
            }
            .launchIn(lifecycleScope)
        // The bottom chapter-title pill is pure chrome and is rendered straight away, so its
        // Compose option must mirror the setting from the start: seeding it only when the
        // options sheet opened made the setting look dead until the sheet was opened once,
        // both for a fresh chapter and for toggles made in Settings → Reader (issue #514).
        // The flow re-emits on every prefs change, so a live toggle applies immediately.
        settings.observeAsFlow(AppSettings.KEY_READER_CHAPTER_TITLE_BOTTOM) {
            isReaderChapterTitleAtBottom
        }.onEach { enabled ->
            composeReaderController.updateOptions { copy(chapterTitleAtBottom = enabled) }
        }.launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_READER_HIDE_MENU_BLUR) {
            isReaderMenuBlurHidden
        }.onEach { hidden ->
            composeReaderController.updateOptions { copy(hideMenuBlur = hidden) }
        }.launchIn(lifecycleScope)
        // Same reasoning for the pinned floating column (issue #683): the column is pure chrome
        // outside the options sheet, so the setting has to reach it without opening the sheet.
        settings.observeAsFlow(AppSettings.KEY_READER_FLOATING_CONTROLS_PINNED) {
            isReaderFloatingControlsPinned
        }.onEach { pinned ->
            composeReaderController.updateOptions { copy(floatingControlsPinned = pinned) }
        }.launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_READER_KEEP_BACK_IN_IMMERSIVE) {
            keepReaderBackInImmersive
        }.onEach(composeReaderController::setKeepBackInImmersive).launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_READER_DOUBLE_TAP_DRAG_REVERSED) {
            isReaderDoubleTapDragReversed
        }.onEach(composeReaderController::setReverseDoubleTapDrag).launchIn(lifecycleScope)
        settings.observeAsFlow(setOf(AppSettings.KEY_READER_LIVE_SEEK, AppSettings.KEY_READER_SLIDER_PREVIEW)) {
            isReaderLiveSeekEnabled to isReaderSliderPreviewEnabled
        }.onEach { (live, preview) ->
            composeReaderController.updateActions { copy(liveSeek = live, sliderPreviewEnabled = preview) }
        }.launchIn(lifecycleScope)
        settings.observeAsFlow(AppSettings.KEY_READER_PROGRESS_VISIBLE) {
            isReaderProgressVisible
        }.onEach(composeReaderController::setProgressVisible).launchIn(lifecycleScope)
        settings.observeAsFlow(
            setOf(
                AppSettings.KEY_READER_PROGRESS_POSITION,
                AppSettings.KEY_READER_SIDE_PROGRESS_MODES,
                AppSettings.KEY_READER_SIDE_PROGRESS_HEIGHT,
            ),
        ) { readerSideProgressSettings }
            .onEach(composeReaderController::setSideProgressSettings)
            .launchIn(lifecycleScope)
        viewModel.translationLayerState.onEach {
            currentTranslationLayerState = it
            updateTranslationToggleButton()
        }.launchIn(lifecycleScope)
        viewModel.chapterTranslationProgress.onEach(::onChapterTranslationProgressChanged)
            .launchIn(lifecycleScope)
        viewModel.onRemoteTranslationConsentRequired.onEach {
            checkActiveTranslationConsentIfNeeded()
        }.launchIn(lifecycleScope)

        observeWindowLayout()

        // Apply initial double-mode considering foldable setting
        applyDoubleModeAuto()

        // Listen for layout changes (e.g., entering/exiting split-screen)
        window.decorView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyDoubleModeAuto()
        }

        // Restore open sheet state across configuration / foldable display recreation without
        // reopening a sheet the user deliberately dismissed before folding.
        if (savedInstanceState != null) {
            val restoredChaptersTab = savedInstanceState.getInt(STATE_CHAPTERS_TAB_ID, DETAILS_TAB_CHAPTERS)
            if (restoredChaptersTab != DETAILS_TAB_CHAPTERS) {
                composeReaderController.selectChaptersTab(restoredChaptersTab)
            }
            if (savedInstanceState.getBoolean(STATE_OPTIONS_VISIBLE, false)) {
                val restoredDest = savedInstanceState.getString(STATE_OPTIONS_DESTINATION)
                    ?.let { name -> ReaderMenuDestination.entries.firstOrNull { it.name == name } }
                    ?: ReaderMenuDestination.PAGE
                val restoredTab = savedInstanceState.getString(STATE_OPTIONS_SETTINGS_TAB)
                    ?.let { name -> ReaderSettingsTab.entries.firstOrNull { it.name == name } }
                    ?: ReaderSettingsTab.LAYOUT
                openMenu(initialDestination = restoredDest, initialSettingsTab = restoredTab)
            } else if (savedInstanceState.getBoolean(STATE_CHAPTERS_VISIBLE, false)) {
                setUiIsVisible(true)
                composeReaderController.toggleChapters(defaultTab = restoredChaptersTab)
            } else {
                areControlsRestored = savedInstanceState.getBoolean(STATE_CONTROLS_VISIBLE, false)
                setUiIsVisible(areControlsRestored)
                when {
                    savedInstanceState.getBoolean(STATE_TOOLS_VISIBLE, false) -> composeReaderController.showTools()
                    savedInstanceState.getBoolean(STATE_AUTO_SCROLL_VISIBLE, false) ->
                        composeReaderController.showAutoScroll()
                }
            }
            if (!EditionProfile.isPure) {
                savedInstanceState.getString(STATE_GLOSSARY_KEY)?.let { key ->
                    composeReaderController.showGlossary(
                        GlossaryBook(key, savedInstanceState.getLong(STATE_GLOSSARY_MANGA_ID)),
                    )
                }
                savedInstanceState.getInt(STATE_NAMES_FOUND, 0).takeIf { it > 0 }?.let(::showNamesFound)
            }
        }
    }

    private fun showNamesFound(count: Int) {
        if (EditionProfile.isPure) return
        namesFound = count
        composeReaderController.showMessage(
            text = getString(R.string.book_glossary_names_found, count),
            durationMillis = REQUEST_DURATION,
            actionLabel = getString(R.string.book_glossary_names_found_action),
            onAction = { composeReaderController.showGlossary() },
            secondaryActionLabel = getString(R.string.book_glossary_names_found_later),
            isRequest = true,
        )
    }

    override fun onResume() {
        super.onResume()
        // State saving also runs when this Activity stays alive in the background. The
        // retained pager need not report its anchor again before the next two-page turn.
        viewModel.clearTransientCrossChapterSuppression()
        if (!enableTranslationAfterSetup) {
            checkActiveTranslationConsentIfNeeded()
            return
        }
        enableTranslationAfterSetup = false
        if (!viewModel.hasTranslationEngineConfigured()) {
            return
        }
        viewModel.getTranslationBypassHint(this)?.let { hint ->
            composeReaderController.showMessage(hint, 2000L)
            return
        }
        runWithRemoteTranslationConsent {
            enableTranslationLayerNow(showLongPressHint = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::composeReaderController.isInitialized) {
            val currentState = composeReaderController.getCurrentState()
            viewModel.beginTransientStateSuppression(currentState)
            viewModel.saveCurrentState(currentState)
            outState.putBoolean(STATE_OPTIONS_VISIBLE, composeReaderController.isOptionsVisible)
            outState.putString(STATE_OPTIONS_DESTINATION, composeReaderController.activeOptionsDestination.name)
            outState.putString(STATE_OPTIONS_SETTINGS_TAB, composeReaderController.activeOptionsSettingsTab.name)
            outState.putBoolean(STATE_CHAPTERS_VISIBLE, composeReaderController.isChaptersVisible)
            outState.putInt(STATE_CHAPTERS_TAB_ID, composeReaderController.activeChaptersTabId)
            outState.putBoolean(STATE_CONTROLS_VISIBLE, areControlsVisible)
            outState.putBoolean(STATE_TOOLS_VISIBLE, composeReaderController.isToolsVisible)
            outState.putBoolean(STATE_AUTO_SCROLL_VISIBLE, composeReaderController.isAutoScrollVisible)
            composeReaderController.glossaryBook?.let {
                outState.putString(STATE_GLOSSARY_KEY, it.key)
                outState.putLong(STATE_GLOSSARY_MANGA_ID, it.mangaId)
            }
            if (composeReaderController.isRequestVisible) outState.putInt(STATE_NAMES_FOUND, namesFound)
        }
        outState.putBoolean(STATE_TRANSLATION_SHORTCUT_VISIBLE, translationShortcutVisibleForSession)
        outState.putBoolean(STATE_ENABLE_TRANSLATION_AFTER_SETUP, enableTranslationAfterSetup)
        super.onSaveInstanceState(outState)
    }

    override fun getParentActivityIntent(): Intent? {
        val manga = viewModel.getContentOrNull() ?: return null
        return AppRouter.detailsIntent(this, manga)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::scrollTimer.isInitialized) {
            scrollTimer.onUserInteraction()
            idlingDetector.onUserInteraction()
        }
    }

    override fun onPause() {
        tvKeyDispatcher.reset()
        super.onPause()
        if (::composeReaderController.isInitialized) {
            viewModel.saveCurrentState(composeReaderController.getCurrentState())
            viewModel.onPause()
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.onStop()
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        viewModel.getContentOrNull()?.publicUrl?.toUriOrNull()?.let { outContent.webUri = it }
    }

    override fun isNsfwContent(): Flow<Boolean> = viewModel.isContentNsfw

    override fun onIdle() {
        viewModel.saveCurrentState(composeReaderController.getCurrentState())
        viewModel.onIdle()
    }

    private fun onInitReader(mode: ReaderMode?) {
        if (mode == null) {
            return
        }
        if (mode.isContinuous) {
            eInkRefreshPolicy.reset()
            composeReaderController.clearEInkRefresh()
        }
        if (composeReaderController.readerMode != mode) {
            composeReaderController.updateConfiguration(mode, isDoubleReaderMode)
        }
        if (composeReaderController.isOptionsVisible) {
            // A detected mode did not come from the open panel, so the panel has to be told.
            composeReaderController.updateOptions {
                if (this.mode == mode) this else copy(mode = mode, cropPages = settings.isPagesCropEnabled(mode))
            }
        }
        // The controls are only shown for a moment at first, unless they were open before a rotation.
        val keepControls = areControlsRestored
        areControlsRestored = false
        if (areControlsVisible && !keepControls &&
            !composeReaderController.isOptionsVisible &&
            !composeReaderController.isChaptersVisible
        ) {
            lifecycle.postDelayed(TimeUnit.SECONDS.toMillis(1), hideUiRunnable)
        }
        composeReaderController.updateActions { copy(sliderReversed = mode == ReaderMode.REVERSED) }
    }

    private fun onLoadingStateChanged(value: Pair<Boolean, Boolean>) {
        val (isLoading, hasPages) = value
        val showLoadingLayout = isLoading && !hasPages
        composeReaderController.setLoadingVisible(showLoadingLayout)
        if (isLoading && hasPages && !composeReaderController.isRequestVisible) {
            composeReaderController.hideMessage()
        }
        invalidateOptionsMenu()
    }

    private fun onGridTouch(area: TapGridArea) {
        if (isReaderResumed()) controlDelegate.onGridTouch(area)
    }

    private fun onReaderBackPressed() {
        if (composeReaderController.closeExpandedPanel()) return
        if (composeReaderController.isChromeControlsVisible) {
            setUiIsVisible(false)
        } else {
            dispatchNavigateUp()
        }
    }

    private fun onGridLongTouch(area: TapGridArea, position: androidx.compose.ui.geometry.Offset, size: androidx.compose.ui.unit.IntSize) {
        if (isReaderResumed()) {
            val width = size.width
            val height = size.height
            viewModel.setTargetPageBySide(position.x, width, isDoubleReaderMode)

            val isMenuTrigger = if (isDoubleReaderMode && width > 0 && height > 0) {
                val x = position.x
                val y = position.y
                val inVerticalCenter = y > height * 0.25f && y < height * 0.75f
                val inLeftPageCenter = x > width * 0.125f && x < width * 0.375f
                val inRightPageCenter = x > width * 0.625f && x < width * 0.875f
                inVerticalCenter && (inLeftPageCenter || inRightPageCenter)
            } else {
                false
            }

            if (isMenuTrigger) {
                openMenu()
            } else {
                controlDelegate.onGridLongTouch(area)
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        superResolutionManager.onReaderTouch(ev.actionMasked)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Route hidden-chrome TV keys before a focused Compose pager can consume them.
        when (
            tvKeyDispatcher.dispatch(
                keyCode = event.keyCode,
                action = event.action,
                isTvPresentation = isTvPresentation,
                controlsVisible = isReaderControlsVisible,
                repeatCount = event.repeatCount,
            )
        ) {
            ReaderTvKeyDispatcher.Action.DISPATCH_TO_READER -> {
                controlDelegate.onKeyDown(event.keyCode, event)
                return true
            }
            ReaderTvKeyDispatcher.Action.CONSUME -> return true
            ReaderTvKeyDispatcher.Action.DELEGATE -> Unit
        }
        if (
            settings.isReaderVolumeButtonsEnabled &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    val delta = when (event.keyCode) {
                        KeyEvent.KEYCODE_VOLUME_UP -> if (settings.isReaderNavigationInverted) 1 else -1
                        else -> if (settings.isReaderNavigationInverted) -1 else 1
                    }
                    switchPageBy(delta)
                    true
                }
                KeyEvent.ACTION_UP -> true
                else -> true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val tvKeyDispatcher = ReaderTvKeyDispatcher()

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // TV navigation was already routed in dispatchKeyEvent. A delegated control press
        // must not turn into page navigation through the Activity's unhandled-key fallback.
        if (isTvPresentation && isReaderTvNavigationKey(keyCode)) {
            return super.onKeyDown(keyCode, event)
        }
        return controlDelegate.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return controlDelegate.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)
    }

    override fun onChapterSelected(chapter: ContentChapter): Boolean {
        dismissChapterPagesSheet()
        viewModel.recordExplicitJump(ReaderState(chapter.id, 0, 0), "chapter_list")
        viewModel.switchChapter(chapter.id, 0)
        return true
    }

    override fun onPageSelected(page: ReaderPage): Boolean {
        dismissChapterPagesSheet()
        lifecycleScope.launch(Dispatchers.Default) {
            val pages = viewModel.content.value.pages
            val index = pages.indexOfFirst { it.chapterId == page.chapterId && it.id == page.id }
            if (index != -1) {
                withContext(Dispatchers.Main) {
                    viewModel.recordExplicitJump(ReaderState(page.chapterId, page.index, 0), "page")
                    composeReaderController.switchPageTo(index, true)
                }
            } else {
                viewModel.recordExplicitJump(ReaderState(page.chapterId, page.index, 0), "page")
                viewModel.switchChapter(page.chapterId, page.index)
            }
        }
        return true
    }

    private fun dismissChapterPagesSheet() {
        composeReaderController.hideChapters()
        composeReaderController.closeOptions()
    }

    fun onReaderModeChanged(mode: ReaderMode) {
        val stateBeforeSwitch = composeReaderController.getCurrentState()
        Log.d(
            LOG_TAG,
            "onReaderModeChanged: mode=$mode, currentMode=${composeReaderController.readerMode}, " +
                "stateBeforeSwitch=$stateBeforeSwitch, reader=${composeReaderController.javaClass.simpleName}",
        )
        viewModel.saveCurrentState(stateBeforeSwitch)
        viewModel.switchMode(mode)
    }

    fun onSplitModeChanged(isEnabled: Boolean) {
        viewModel.reload()
    }

    fun onDoubleModeChanged(isEnabled: Boolean) {
        // Combine manual toggle with foldable auto setting
        applyDoubleModeAuto(isEnabled)
    }

    private fun applyDoubleModeAuto(manualEnabled: Boolean? = null) {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Also enable dual-page in split-screen when aspect ratio is close to square
        // This handles foldable devices in split-screen mode
        val windowWidth = window.decorView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val windowHeight = window.decorView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val aspectRatio = if (windowHeight > 0) windowWidth.toFloat() / windowHeight else 0f
        // If aspect ratio >= 0.7 (width is at least 70% of height, i.e. close to square or wider),
        // consider it suitable for dual-page. This covers split-screen on foldables where the
        // window is not extremely narrow.
        val isNearSquareOrWider = aspectRatio >= 0.7f
        val isSuitableForDual = isNearSquareOrWider

        // Auto double-page on foldable when device is unfolded (half-opened or flat)
        val autoFoldable = settings.isReaderDoubleOnFoldable && isFoldUnfolded && isSuitableForDual
        val manualLandscape = (manualEnabled ?: settings.isReaderDoubleOnLandscape) && isLandscape && isSuitableForDual
        val autoSplitScreen = settings.isReaderDoubleOnFoldable && isSuitableForDual && !isLandscape

        val autoEnabled = autoFoldable || manualLandscape || autoSplitScreen
        Log.d(
            LOG_TAG,
            "applyDoubleModeAuto: manualEnabled=$manualEnabled, isLandscape=$isLandscape, " +
                "window=${windowWidth}x${windowHeight}, aspectRatio=$aspectRatio, " +
                "isSuitableForDual=$isSuitableForDual, isFoldUnfolded=$isFoldUnfolded, " +
                "autoFoldable=$autoFoldable, manualLandscape=$manualLandscape, " +
                "autoSplitScreen=$autoSplitScreen, autoEnabled=$autoEnabled, " +
                "currentMode=${composeReaderController.readerMode}, reader=${composeReaderController.javaClass.simpleName}, " +
                "viewModelState=${viewModel.getCurrentState()}, composeState=${composeReaderController.getCurrentState()}",
        )
        isDoubleReaderMode = autoEnabled
        composeReaderController.setDoublePageEnabled(autoEnabled)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        tvPresentationEnabled = resolveUiPresentationConfig(this, settings).isTv
        Log.d(
            LOG_TAG,
            "onConfigurationChanged: orientation=${newConfig.orientation}, " +
                "isDoubleReaderMode=$isDoubleReaderMode, currentMode=${composeReaderController.readerMode}, " +
                "reader=${composeReaderController.javaClass.simpleName}, " +
                "viewModelState=${viewModel.getCurrentState()}, composeState=${composeReaderController.getCurrentState()}",
        )
        applyDoubleModeAuto()
        updateTranslationToggleButton()
    }


    private fun setKeepScreenOn(isKeep: Boolean) {
        if (isKeep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setUiIsVisible(isUiVisible: Boolean) {
        areControlsVisible = isUiVisible
        viewModel.isMenuVisible.value = isUiVisible
        composeReaderController.setControlsVisible(isUiVisible)
        val isFullscreen = settings.isReaderFullscreenEnabled
        systemUiController.setSystemUiVisible(isUiVisible || !isFullscreen)
        spaceSwitcherDelegate.setControlsVisible(
            visible = isUiVisible,
            hideWithControlsTransition = !isUiVisible && isAnimationsEnabled,
        )
    }

    override fun switchPageBy(delta: Int) {
        composeReaderController.switchPageBy(delta)
    }

    override fun switchChapterBy(delta: Int) {
        Log.d(
            LOG_TAG,
            "switchChapterBy: delta=$delta, currentState=${viewModel.getCurrentState()}, " +
                "reader=${composeReaderController.javaClass.simpleName}",
        )
        viewModel.switchChapterBy(delta)
    }

    override fun openMenu() {
        openMenu(
            initialDestination = ReaderMenuDestination.PAGE,
            initialSettingsTab = ReaderSettingsTab.LAYOUT,
        )
    }

    private fun openMenu(
        initialDestination: ReaderMenuDestination,
        initialSettingsTab: ReaderSettingsTab,
    ) {
        setUiIsVisible(true)
        viewModel.saveCurrentState(composeReaderController.getCurrentState())
        composeReaderController.showOptions(
            ComposeReaderOptionsState(
                mode = composeReaderController.readerMode,
                continuousHorizontalReversed = settings.isContinuousHorizontalReversed,
                chaptersReversed = viewModel.isChapterOrderReversed.value,
                // A local chapter is already on the device, so its download cell has nothing to fetch.
                canDownloadChapter = viewModel.getContentOrNull()?.isLocal == false,
                webtoonSceneReader = settings.isExperimentalSceneReaderEnabled,
                pagedSceneReader = settings.isExperimentalPagedSceneReaderEnabled,
                animation = settings.readerAnimation,
                zoomMode = settings.zoomMode,
                panBeforePageTurn = settings.isReaderPanBeforePageTurnEnabled,
                doublePage = settings.isReaderDoubleOnLandscape,
                doublePageFoldable = settings.isReaderDoubleOnFoldable,
                smartZoom = settings.isReaderSmartZoomEnabled,
                bubbleDictionary = settings.isReaderBubbleDictionaryEnabled.takeIf { !EditionProfile.isPure },
                doublePageCover = settings.isReaderDoubleCoverPage,
                splitPages = settings.isReaderSplitPagesEnabled,
                fullscreen = settings.isReaderFullscreenEnabled,
                cropPages = settings.isPagesCropEnabled(composeReaderController.readerMode),
                optimization = settings.isReaderOptimizationEnabled,
                preloadReduction = settings.isReaderPreloadReductionEnabled,
                chapterTitleAtBottom = settings.isReaderChapterTitleAtBottom,
                hideMenuBlur = settings.isReaderMenuBlurHidden,
                floatingControlsPinned = settings.isReaderFloatingControlsPinned,
                superResolution = settings.isReaderSuperResolutionEnabled,
                background = settings.readerBackground,
                colorFilter = viewModel.readerSettingsProducer.value.colorFilter,
                comparisonMode = settings.readerComparisonMode,
                upsamplingMode = settings.readerUpsamplingMode,
                downsamplingMode = settings.readerDownsamplingMode,
                initialDestination = initialDestination,
                initialSettingsTab = initialSettingsTab,
                isBookmarked = viewModel.isBookmarkAdded.value,
                translationEnabled = settings.isReaderTranslationEnabled,
                glossaryWaitingNames = viewModel.waitingNamesCount(),
                translationShowTranslated = settings.isReaderTranslationShowTranslated,
                translationSourceLanguage = settings.readerTranslationSourceLanguage,
                translationTargetLanguage = settings.readerTranslationTargetLanguage,
                translationOcrMode = settings.readerTranslationOcrMode,
            ),
        )
        loadImageServerOptions()
    }

    private fun loadImageServerOptions() {
        val source = viewModel.getContentOrNull()?.source ?: return
        lifecycleScope.launch {
            val options = ImageServerDelegate(mangaRepositoryFactory, source).loadOptions()
            composeReaderController.updateOptions { copy(imageServer = options) }
        }
    }

    private fun updateImageServer(value: String?) {
        val source = viewModel.getContentOrNull()?.source ?: return
        lifecycleScope.launch {
            val changed = ImageServerDelegate(mangaRepositoryFactory, source).select(value)
            if (changed) {
                composeReaderController.updateOptions {
                    copy(imageServer = imageServer?.copy(selectedValue = value))
                }
                viewModel.reload()
            }
        }
    }

    private fun openCurrentChapterInBrowser() {
        val manga = viewModel.getContentOrNull() ?: return
        val chapter = viewModel.uiState.value?.chapter
        val source = chapter?.source ?: manga.source
        lifecycleScope.launch {
            val sourceChapterUrl = when {
                chapter == null -> null
                source.name.startsWith("MIHON_") -> (mangaRepositoryFactory.create(source) as? MihonMangaRepository)
                    ?.getChapterBrowserUrl(chapter)
                (manga.source as? JsonContentSource)?.entity?.type == JsonSourceType.LNREADER ->
                    LNReaderContentRepository.chapterBrowserUrl(manga.publicUrl, chapter.url)
                else -> null
            }
            val url = resolveChapterBrowserUrl(
                publicUrl = manga.publicUrl,
                contentUrl = manga.url,
                chapterUrl = chapter?.url,
                sourceName = source.name,
                sourceChapterUrl = sourceChapterUrl,
            )
            if (url != null) {
                router.openBrowser(url, manga.source, if (chapter == null) manga.title else chapter.title)
            } else {
                composeReaderController.showMessage(getString(R.string.open_in_browser_unavailable), TOAST_DURATION)
            }
        }
    }

    override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
        return composeReaderController.scrollBy(delta, smooth)
    }

    override fun toggleUiVisibility() {
        val isVisible = isChromeOnScreen
        if (!isVisible) {
            if (scrollTimer.isActive.value && settings.isReaderAutoscrollPauseOnUi && !scrollTimer.isManuallyPaused.value) {
                scrollTimer.setManuallyPaused(true)
                composeReaderController.updateAutoScroll { copy(visible = true) }
                return
            }
        }
        setUiIsVisible(!isVisible)
    }

    override fun isReaderResumed(): Boolean {
        return composeReaderController.isReaderResumed
    }

    override fun onBookmarkClick() {
        viewModel.toggleBookmark()
    }

    override fun onDownloadClick() {
        viewModel.downloadCurrentChapter()
    }

    override fun onSavePageClick() {
        withSpreadPageChoice { page -> viewModel.saveCurrentPage(pageSaveHelper, page) }
    }

    /** Long press on save: crop (and stitch) first, after warning that the result is a re-encoded still. */
    private fun onSavePageLongClick() {
        confirmCropAndSave {
            withSpreadPageChoice { page -> viewModel.cropAndSaveCurrentPage(pageSaveHelper, page) }
        }
    }

    private fun onCropSaveClick() {
        withSpreadPageChoice { page ->
            viewModel.cropAndSaveCurrentPage(pageSaveHelper, page, asSeparateCopy = true)
        }
    }

    private fun confirmCropAndSave(
        title: Int = R.string.crop_and_save_page,
        message: Int = R.string.crop_and_save_page_message,
        onConfirm: () -> Unit,
    ) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.crop_pages) { _, _ -> onConfirm() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onCropNoteClick() {
        withSpreadPageChoice { page -> viewModel.cropAndAnnotateCurrentPage(pageSaveHelper, page) }
    }

    /**
     * On a two-page spread, asks which page to use unless a long press already picked a side. Left and
     * right are as shown on screen, so right-to-left reading mirrors the spread's reading order.
     */
    private fun withSpreadPageChoice(action: (ReaderPage?) -> Unit) {
        val spread = viewModel.getVisibleSpreadPages()
        if (!isDoubleReaderMode || spread.size != 2 || viewModel.targetPagePosition.value != null) {
            action(null)
            return
        }
        val reversed = composeReaderController.readerMode == ReaderMode.REVERSED
        val left = if (reversed) spread[1] else spread[0]
        val right = if (reversed) spread[0] else spread[1]
        composeReaderController.showSelectionDialog(
            title = getString(R.string.reader_spread_page_choice),
            entries = listOf(
                getString(R.string.reader_spread_left_page, left.index + 1),
                getString(R.string.reader_spread_right_page, right.index + 1),
            ),
        ) { which -> action(if (which == 0) left else right) }
    }

    override fun onScrollTimerClick(isLongClick: Boolean) {
        if (isLongClick) {
            scrollTimer.setActive(!scrollTimer.isActive.value)
        } else {
            composeReaderController.updateAutoScroll {
                copy(active = scrollTimer.isActive.value, manuallyPaused = scrollTimer.isManuallyPaused.value)
            }
            composeReaderController.toggleAutoScroll()
        }
    }

    override fun onTranslateClick() {
        toggleTranslationLayer()
    }

    override fun onTranslateLongClick(): Boolean {
        showTranslationLanguageQuickActions()
        return true
    }

    override fun toggleScreenOrientation() {
        if (screenOrientationHelper.toggleScreenOrientation()) {
            composeReaderController.showMessage(
                getString(
                    if (screenOrientationHelper.isLocked) {
                        R.string.screen_rotation_locked
                    } else {
                        R.string.screen_rotation_unlocked
                    },
                ),
                TOAST_DURATION,
            )
        }
    }

    private fun seekFromProgress(index: Int, commit: Boolean) {
        val seek = progressSeek ?: return
        if (seek.origin.chapterId != viewModel.getCurrentState()?.chapterId) return
        seek.seek(
            index = index,
            commit = commit,
            pages = viewModel.content.value.pages,
            recordJump = { from, to -> viewModel.recordExplicitJump(to, "page", fromState = from) },
            switchPage = { composeReaderController.switchPageTo(it, smooth = false) },
        )
    }

    override fun switchPageTo(index: Int) {
        val pages = viewModel.getCurrentChapterPages()
        val page = pages?.getOrNull(index) ?: return
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return
        onPageSelected(ReaderPage(page, index, chapterId))
    }

    private fun onReaderBarChanged(isBarEnabled: Boolean) {
        composeReaderController.updateInfoBar { copy(visible = isBarEnabled) }
    }

    private fun onUiStateChanged(pair: Pair<ReaderUiState?, ReaderUiState?>) {
        val (previous: ReaderUiState?, uiState: ReaderUiState?) = pair
        title = uiState?.mangaName ?: getString(R.string.loading_)
        updateReaderInfoBar(uiState)
        updateTranslationToggleButton()
        if (uiState == null) {
            composeReaderController.setTitle(title.toString(), "")
            composeReaderController.updateActions {
                copy(sliderValue = 0f, sliderMax = 1, sliderEnabled = false)
            }
            return
        }
        val chapterTitle = uiState.getChapterTitle(resources)
        val chromeSubtitle = if (uiState.incognito) getString(R.string.incognito_mode) else chapterTitle
        composeReaderController.setTitle(title.toString(), chromeSubtitle)
        if (
            settings.isReaderChapterToastEnabled &&
            chapterTitle != previous?.getChapterTitle(resources) &&
            chapterTitle.isNotEmpty()
        ) {
            composeReaderController.showMessage(chapterTitle, TOAST_DURATION)
        }
        val shouldRefreshEInk = eInkRefreshPolicy.shouldRefresh(
            enabled = settings.isEInkModeEnabled && settings.isEInkRefreshEnabled,
            isPagedMode = viewModel.readerMode.value?.isPaged == true,
            previous = previous?.let { EInkPageIdentity(it.chapter.id, it.currentPage) },
            current = EInkPageIdentity(uiState.chapter.id, uiState.currentPage),
            interval = settings.eInkRefreshEveryPages,
        )
        if (shouldRefreshEInk) {
            composeReaderController.showEInkRefresh(
                durationMillis = settings.eInkRefreshDurationMillis,
                colorArgb = settings.eInkRefreshColor.colorInt,
            )
        }
        composeReaderController.updateActions {
            copy(
                sliderValue = if (uiState.isSliderAvailable()) uiState.currentPage.toFloat() else 0f,
                sliderMax = if (uiState.isSliderAvailable()) uiState.totalPages - 1 else 1,
                sliderEnabled = uiState.isSliderAvailable(),
                previousEnabled = uiState.hasPreviousChapter(),
                nextEnabled = uiState.hasNextChapter(),
                pageLabel = "${uiState.currentPage + 1}/${uiState.totalPages}",
            )
        }
    }

    private fun updateReaderInfoBar(uiState: ReaderUiState?) {
        composeReaderController.updateInfoBar {
            copy(
                text = uiState?.let {
                    getString(
                        R.string.reader_info_pattern,
                        it.chapterNumber,
                        it.chaptersTotal,
                        it.currentPage + 1,
                        it.totalPages,
                    )
                }.orEmpty(),
                progressText = uiState?.takeIf { it.percent in 0f..1f }?.let {
                    getString(
                        R.string.percent_string_pattern,
                        (it.percent * 100).roundToInt(),
                    )
                }.orEmpty(),
                showSystemStatus = settings.isReaderFullscreenEnabled,
            )
        }
    }

    private fun updateTranslationToggleButton() {
        val shouldShow = viewModel.shouldShowTranslationToggle()
        val isShowingTranslated = settings.isReaderTranslationEnabled && settings.isReaderTranslationShowTranslated
        val contentDescription = when {
            currentTranslationLayerState == TranslationLayerState.GENERATING ->
                getString(R.string.reader_translation_layer_generating)

            currentTranslationLayerState == TranslationLayerState.FAILED && isShowingTranslated ->
                getString(R.string.reader_translation_layer_failed)

            isShowingTranslated ->
                getString(R.string.reader_translation_toggle_show_original)

            else ->
                getString(R.string.reader_translation_toggle_show_translated)
        }
        composeReaderController.updateActions {
            copy(
                translateRequestedVisible = shouldShow,
                translateActive = isShowingTranslated,
                translateContentDescription = contentDescription,
            )
        }
    }

    private fun toggleTranslationLayer() {
        if (EditionProfile.isPure) return
        if (!viewModel.hasTranslationEngineConfigured()) {
            enableTranslationAfterSetup = true
            router.openTranslationSettings()
            return
        }
        viewModel.getTranslationBypassHint(this)?.let { hint ->
            composeReaderController.showMessage(hint, 2000L)
            return
        }
        if (settings.isReaderTranslationEnabled) {
            translationShortcutVisibleForSession = true
            settings.isReaderTranslationShowTranslated = !settings.isReaderTranslationShowTranslated
        } else {
            runWithRemoteTranslationConsent {
                enableTranslationLayerNow(showLongPressHint = true)
            }
        }
    }

    private fun enableTranslationLayerNow(showLongPressHint: Boolean) {
        if (EditionProfile.isPure) return
        translationShortcutVisibleForSession = true
        settings.isReaderTranslationShowTranslated = true
        settings.isReaderTranslationEnabled = true
        composeReaderController.updateOptions {
            copy(translationEnabled = true, translationShowTranslated = true)
        }
        composeReaderController.updateActions {
            copy(translateContextualVisible = true)
        }
        updateTranslationToggleButton()
        if (showLongPressHint) {
            composeReaderController.showMessage(getString(R.string.reader_translation_long_press_hint), 2500L)
        }
    }

    private fun runRetranslation(action: () -> Unit) {
        if (EditionProfile.isPure) return
        if (!viewModel.hasTranslationEngineConfigured() || viewModel.isTranslationBypassedForCurrentContent()) {
            toggleTranslationLayer()
            return
        }
        runWithRemoteTranslationConsent {
            if (!settings.isReaderTranslationEnabled) enableTranslationLayerNow(showLongPressHint = false)
            action()
        }
    }

    private fun runWithRemoteTranslationConsent(onAllowed: () -> Unit) {
        when (
            val decision = settings.evaluateRemoteTranslationConsent(
                isNovel = false,
                customProviderLabel = getString(R.string.ai_api_provider_custom),
            )
        ) {
            RemoteTranslationConsentDecision.Allowed -> onAllowed()
            is RemoteTranslationConsentDecision.RequiresConsent -> {
                pendingRemoteTranslationConsent = PendingRemoteTranslationConsent(
                    request = decision.request,
                    onConfirm = onAllowed,
                )
            }
        }
    }

    private fun checkActiveTranslationConsentIfNeeded() {
        if (!settings.isReaderTranslationEnabled || pendingRemoteTranslationConsent != null) {
            return
        }
        val decision = settings.evaluateRemoteTranslationConsent(
            isNovel = false,
            customProviderLabel = getString(R.string.ai_api_provider_custom),
        )
        if (decision is RemoteTranslationConsentDecision.RequiresConsent) {
            viewModel.cancelTranslationTasks()
            pendingRemoteTranslationConsent = PendingRemoteTranslationConsent(
                request = decision.request,
                onConfirm = { viewModel.refreshTranslationDisplay() },
                onDismiss = ::disableTranslationAfterConsentCancelled,
            )
        }
    }

    private fun disableTranslationAfterConsentCancelled() {
        viewModel.cancelTranslationTasks()
        settings.isReaderTranslationEnabled = false
        settings.isReaderTranslationShowTranslated = false
        composeReaderController.updateOptions {
            copy(translationEnabled = false, translationShowTranslated = false)
        }
        updateTranslationToggleButton()
    }

    private fun onChapterTranslationProgressChanged(progress: ReaderViewModel.ChapterTranslationProgress?) {
        if (progress == null) {
            lastMangaTranslationProgress = null
            updateReaderInfoBar(viewModel.uiState.value)
            return
        }
        lastMangaTranslationProgress = progress
        if (!settings.isReaderTranslationEnabled) {
            return
        }
        composeReaderController.updateInfoBar {
            copy(text = getString(R.string.reader_translation_status_compact, progress.readyCount, progress.totalCount))
        }
    }

    private fun showTranslationLanguageQuickActions() {
        if (EditionProfile.isPure) return
        val actions = arrayOf(
            getString(R.string.reader_translation_quick_change_source),
            getString(R.string.reader_translation_quick_change_target),
            getString(R.string.reader_translation_quick_swap_languages),
        )
        composeReaderController.showSelectionDialog(
            title = getString(R.string.reader_translation_quick_actions),
            entries = actions.toList(),
        ) { which ->
                when (which) {
                    0 -> showTranslationLanguagePicker(
                        titleRes = R.string.reader_translation_source_lang,
                        entriesRes = R.array.reader_translation_source_languages,
                        valuesRes = R.array.values_reader_translation_source_languages,
                        currentValue = settings.readerTranslationSourceLanguage,
                    ) { selected ->
                        settings.readerTranslationSourceLanguage = selected
                        showTranslationLanguageChangedMessage(
                            R.string.reader_translation_source_lang_updated,
                            selected,
                            isSource = true,
                        )
                    }
                    1 -> showTranslationLanguagePicker(
                        titleRes = R.string.reader_translation_target_lang,
                        entriesRes = R.array.reader_translation_target_languages,
                        valuesRes = R.array.values_reader_translation_target_languages,
                        currentValue = settings.readerTranslationTargetLanguage,
                    ) { selected ->
                        settings.readerTranslationTargetLanguage = selected
                        showTranslationLanguageChangedMessage(
                            R.string.reader_translation_target_lang_updated,
                            selected,
                            isSource = false,
                        )
                    }
                    2 -> swapTranslationLanguages()
                }
            }
    }

    override fun onDestroy() {
        appDiagnostics.record(DiagnosticEvent.COMIC_READER_CLOSE)
        if (isFinishing && !isChangingConfigurations) {
            resetTranslationSession()
            LocalPdfPages.clearPdfRenderers()
        }
        super.onDestroy()
    }

    private fun showTranslationLanguagePicker(
        titleRes: Int,
        entriesRes: Int,
        valuesRes: Int,
        currentValue: String,
        onSelected: (String) -> Unit,
    ) {
        val labels = resources.getStringArray(entriesRes)
        val values = resources.getStringArray(valuesRes)
        val selectedIndex = values.indexOf(currentValue).takeIf { it >= 0 } ?: 0
        composeReaderController.showSelectionDialog(
            title = getString(titleRes),
            entries = labels.toList(),
            selectedIndex = selectedIndex,
        ) { which ->
                onSelected(values[which])
            }
    }

    private fun swapTranslationLanguages() {
        val source = settings.readerTranslationSourceLanguage
        val target = settings.readerTranslationTargetLanguage
        if (isAutoReaderTranslationLanguage(source)) {
            composeReaderController.showMessage(
                getString(R.string.reader_translation_swap_auto_unsupported),
                TOAST_DURATION,
            )
            return
        }
        settings.readerTranslationSourceLanguage = target
        settings.readerTranslationTargetLanguage = source
        composeReaderController.showMessage(
            getString(
                R.string.reader_translation_languages_swapped,
                displayTranslationLanguage(target, isSource = true),
                displayTranslationLanguage(source, isSource = false),
            ),
            TOAST_DURATION,
        )
    }

    private fun showTranslationLanguageChangedMessage(messageRes: Int, value: String, isSource: Boolean) {
        composeReaderController.showMessage(
            getString(messageRes, displayTranslationLanguage(value, isSource)),
            TOAST_DURATION,
        )
    }

    private fun displayTranslationLanguage(value: String, isSource: Boolean): String {
        val valuesRes = if (isSource) {
            R.array.values_reader_translation_source_languages
        } else {
            R.array.values_reader_translation_target_languages
        }
        val entriesRes = if (isSource) {
            R.array.reader_translation_source_languages
        } else {
            R.array.reader_translation_target_languages
        }
        val values = resources.getStringArray(valuesRes)
        val labels = resources.getStringArray(entriesRes)
        val index = values.indexOf(value)
        return if (index in labels.indices) labels[index] else value
    }

    private fun dispatchNavigateUp() {
        if (intent.getBooleanExtra(AppRouter.EXTRA_HAS_IN_APP_CALLER, false)) {
            if (EditionProfile.isPure) finish() else finishAfterTransition()
            return
        }
        val upIntent = parentActivityIntent
        if (upIntent != null) {
            if (!navigateUpTo(upIntent)) startActivity(upIntent)
        } else {
            if (EditionProfile.isPure) finish() else finishAfterTransition()
        }
    }

    // Observe foldable window layout to auto-enable double-page if configured
    private fun observeWindowLayout() {
        WindowInfoTracker.getOrCreate(this)
            .windowLayoutInfo(this)
            .onEach { info ->
                val fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                val unfolded = when (fold?.state) {
                    FoldingFeature.State.HALF_OPENED, FoldingFeature.State.FLAT -> true
                    else -> false
                }
                if (unfolded != isFoldUnfolded) {
                    isFoldUnfolded = unfolded
                    applyDoubleModeAuto()
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun askForIncognitoMode() {
        pendingIncognitoDialog = IncognitoDialogState()
    }

    private fun dismissIncognitoModeDialog() {
        pendingIncognitoDialog = null
        if (EditionProfile.isPure) finish() else finishAfterTransition()
    }

    private fun consumeIncognitoMode(isIncognito: Boolean) {
        val dialog = pendingIncognitoDialog ?: return
        pendingIncognitoDialog = null
        viewModel.setIncognitoMode(isIncognito, dialog.dontAskAgain)
    }

    companion object {

        private const val LOG_TAG = "ReaderDebug"
        private const val TOAST_DURATION = 2000L
        private const val REQUEST_DURATION = 20_000L
        private const val TRANSLATION_PROGRESS_MIN_INTERVAL_MS = 800L
        private const val STATE_TRANSLATION_SHORTCUT_VISIBLE = "translation_shortcut_visible"
        private const val STATE_ENABLE_TRANSLATION_AFTER_SETUP = "enable_translation_after_setup"
        private const val STATE_OPTIONS_VISIBLE = "reader_options_visible"
        private const val STATE_OPTIONS_DESTINATION = "reader_options_destination"
        private const val STATE_OPTIONS_SETTINGS_TAB = "reader_options_settings_tab"
        private const val STATE_CHAPTERS_VISIBLE = "reader_chapters_visible"
        private const val STATE_CHAPTERS_TAB_ID = "reader_chapters_tab_id"
        private const val STATE_CONTROLS_VISIBLE = "reader_controls_visible"
        private const val STATE_TOOLS_VISIBLE = "reader_tools_visible"
        private const val STATE_AUTO_SCROLL_VISIBLE = "reader_auto_scroll_visible"
        private const val STATE_GLOSSARY_KEY = "reader_glossary_key"
        private const val STATE_GLOSSARY_MANGA_ID = "reader_glossary_manga_id"
        private const val STATE_NAMES_FOUND = "reader_names_found"
    }
}

private data class IncognitoDialogState(
    val dontAskAgain: Boolean = false,
)

@Composable
private fun ReaderLoadingErrorDialog(
    message: String,
    resolveActionStringId: Int,
    onDismiss: () -> Unit,
    onResolve: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            if (resolveActionStringId != 0) {
                TvTextButton(onClick = onResolve) {
                    Text(stringResource(resolveActionStringId))
                }
            }
        },
        dismissButton = {
            TvTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun IncognitoModeDialog(
    dontAskAgain: Boolean,
    onDismissRequest: () -> Unit,
    onDontAskAgainChange: (Boolean) -> Unit,
    onIncognitoModeSelected: () -> Unit,
    onDisabledSelected: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_incognito),
                contentDescription = null,
            )
        },
        title = { Text(stringResource(R.string.incognito_mode)) },
        text = {
            Column {
                Text(stringResource(R.string.incognito_mode_hint_nsfw))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = dontAskAgain,
                        onCheckedChange = onDontAskAgainChange,
                    )
                    Text(stringResource(R.string.dont_ask_again))
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TvTextButton(onClick = onDisabledSelected) {
                    Text(stringResource(R.string.disable))
                }
                TvTextButton(onClick = onDismissRequest) {
                    Text(stringResource(android.R.string.cancel))
                }
                TvTextButton(onClick = onIncognitoModeSelected) {
                    Text(stringResource(R.string.incognito))
                }
            }
        },
    )
}
