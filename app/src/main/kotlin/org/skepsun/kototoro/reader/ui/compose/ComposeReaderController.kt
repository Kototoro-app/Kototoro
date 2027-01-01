package org.skepsun.kototoro.reader.ui.compose

import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderSideProgressSettings
import org.skepsun.kototoro.reader.translate.ui.BookGlossarySheet
import org.skepsun.kototoro.reader.translate.domain.nameReviewAllowed
import org.skepsun.kototoro.reader.translate.ui.BookGlossaryViewModel
import org.skepsun.kototoro.reader.translate.ui.GlossaryBook
import org.skepsun.kototoro.reader.ui.ReaderErrorHost
import org.skepsun.kototoro.reader.ui.ReaderNavigator
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.reader.ui.ReaderActionsUiState
import org.skepsun.kototoro.reader.ui.resolveReaderCurrentPagePosition
import org.skepsun.kototoro.reader.ui.resolveReaderInitialPagePosition
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_CHAPTERS
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import kotlin.math.sign

/** Activity-owned Compose reader surface. It replaces the mode-specific Fragment hosts. */
@Stable
internal class ComposeReaderController(
    private val lifecycleOwner: LifecycleOwner,
    private val viewModel: ReaderViewModel,
    private val imagePipeline: DefaultComposeReaderImagePipeline,
    private val errorHost: ReaderErrorHost,
    private val chromeCallbacks: ComposeReaderChromeCallbacks,
    initialEInkModeEnabled: Boolean,
    private val smartZoomModel: SmartZoomModel? = null,
    private val chaptersPanelContent: @Composable (
        Int,
        ReaderChapterPanelUiState,
        (ChapterSelectionUiState?) -> Unit,
        Modifier,
    ) -> Unit = { _, _, _, _ -> },
) : ReaderNavigator {

    private var currentPageKey: Long? by mutableStateOf(null)
    private val reviewDisplay = ReviewDisplay(viewModel) { currentPageKey.takeIf { requestedPageKey == null } }
    private var currentInternalScroll by mutableIntStateOf(viewModel.getCurrentState()?.scroll ?: 0)
    private val pageMetricsStore = ReaderPageMetricsStore()
    private var requestedPageKey by mutableStateOf<Long?>(null)
    private var requestedPositionSmooth by mutableStateOf(false)
    private var scrollRequest: ComposeReaderScrollRequest? by mutableStateOf(null)
    private var cumulativeScrollDelta = 0L
    private var webtoonPageTurnRequest: ComposeWebtoonPageTurnRequest? by mutableStateOf(null)
    private var cumulativeWebtoonPageTurnDelta = 0L
    private var zoomCommand: ComposeReaderZoomCommand? by mutableStateOf(null)
    private var webtoonZoomCommand: ComposeWebtoonZoomCommand? by mutableStateOf(null)
    private var pagedPanTurnHandler: ((Int) -> Boolean)? = null

    private fun registerPagedPanHandler(handler: (Int) -> Boolean): () -> Unit {
        pagedPanTurnHandler = handler
        return {
            if (pagedPanTurnHandler === handler) {
                pagedPanTurnHandler = null
            }
        }
    }
    var readerMode by mutableStateOf(viewModel.readerMode.value ?: ReaderMode.STANDARD)
        private set
    private var isDoublePage by mutableStateOf(false)
    private var layoutGeneration by mutableIntStateOf(0)
    val readerLayoutGeneration: Int
        get() = layoutGeneration
    private var chromeState by mutableStateOf(
        ComposeReaderChromeState(
            controlsVisible = false,
            eInkModeEnabled = initialEInkModeEnabled,
        ),
    )
    private var chaptersTabId by mutableIntStateOf(DETAILS_TAB_CHAPTERS)
    var activeOptionsDestination: ReaderMenuDestination = ReaderMenuDestination.PAGE
        private set
    var activeOptionsSettingsTab: ReaderSettingsTab = ReaderSettingsTab.LAYOUT
        private set
    val activeChaptersTabId: Int
        get() = chaptersTabId
    val isOptionsVisible: Boolean
        get() = chromeState.options.visible
    val isChaptersVisible: Boolean
        get() = chromeState.chaptersVisible
    val isToolsVisible: Boolean
        get() = chromeState.toolsVisible
    val isAutoScrollVisible: Boolean
        get() = chromeState.autoScroll.visible

    /** Whether the message that is shown asks the reader for something. */
    val isRequestVisible: Boolean
        get() = chromeState.message?.isRequest == true

    /** The book whose glossary is open. */
    var glossaryBook by mutableStateOf<GlossaryBook?>(null)
        private set
    private var selectionDialog by mutableStateOf<ReaderSelectionDialogState?>(null)
    private var isChromeEnabled = false
    private var areControlsVisible = true
    private var nextCommandId = 0L
    private var nextMessageId = 0L
    private var nextEInkRefreshId = 0L
    private var messageAction: (() -> Unit)? = null
    private var messageSecondaryAction: (() -> Unit)? = null
    private var lastLayoutAnchor: ReaderState? = null
    private var appearanceRefreshJob: Job? = null
    private var appearancePreviewOwnerPageKey: Long? = null
    private var appearancePreviewRequestId: Long = 0L
    private var failedPreviewPageKey by mutableStateOf<Long?>(null)

    @Composable
    fun Content(showFloatingControlLabels: Boolean) {
        val infoBarEmbedded = !readerMode.isContinuous
        val systemStatus = if (infoBarEmbedded) rememberReaderSystemStatus() else null
        val optionsVisible = chromeState.options.visible
        DisposableEffect(optionsVisible) {
            if (optionsVisible) {
                pageMetricsStore.acquireObserver()
                onDispose { pageMetricsStore.releaseObserver() }
            } else {
                onDispose {}
            }
        }
        val contentPages = if (optionsVisible) {
            viewModel.content.collectAsState().value.pages
        } else {
            emptyList()
        }
        val pipelineRevision = if (optionsVisible) {
            imagePipeline.cacheRevision.collectAsState().value
        } else {
            0L
        }
        val activePageKeyForMetrics = if (optionsVisible) resolveActivePageKey(contentPages) else null
        val companionPageKeyForMetrics = if (optionsVisible) {
            resolveSpreadCompanionPageKey(activePageKeyForMetrics, contentPages)
        } else {
            null
        }
        LaunchedEffect(optionsVisible, activePageKeyForMetrics, companionPageKeyForMetrics, pipelineRevision, contentPages.size) {
            if (!optionsVisible) return@LaunchedEffect
            syncAppearancePreview(activePageKeyForMetrics, contentPages)
            syncPageSourceDimensions(activePageKeyForMetrics, companionPageKeyForMetrics)
        }
        val metricsRevision by pageMetricsStore.revision.collectAsState()
        val effectiveChromeState = if (optionsVisible) {
            @Suppress("UNUSED_EXPRESSION")
            metricsRevision
            @Suppress("UNUSED_EXPRESSION")
            pipelineRevision
            val liveResolution = pageMetricsStore.resolve(
                primaryPageKey = activePageKeyForMetrics,
                secondaryPageKey = companionPageKeyForMetrics,
                authoritativeOriginalSize = imagePipeline.cachedSourceDimensions(activePageKeyForMetrics),
                secondaryAuthoritativeOriginalSize = imagePipeline.cachedSourceDimensions(companionPageKeyForMetrics),
            )
            if (chromeState.options.pageResolution != liveResolution) {
                chromeState.copy(options = chromeState.options.copy(pageResolution = liveResolution))
            } else {
                chromeState
            }
        } else {
            chromeState
        }
        val review = if (nameReviewAllowed(viewModel.isIncognitoMode.collectAsState().value)) {
            reviewDisplay.also { it.syncFocusedKey() }
        } else null
        CompositionLocalProvider(
            LocalReaderPageMetricsStore provides pageMetricsStore,
            LocalReviewDisplay provides review,
        ) {
            ComposeReaderActivityScaffold(
                state = effectiveChromeState,
                showFloatingControlLabels = showFloatingControlLabels,
                infoBarEmbedded = infoBarEmbedded,
                readerMode = readerMode,
                isDoublePage = isDoublePage,
                isAutomaticReaderMode = viewModel.isReaderModeAutomatic.collectAsState().value,
                chapterPanelTabId = chaptersTabId,
                chaptersPanelContent = { selectedTabId, panelState, onSelectionStateChange, dragModifier ->
                    chaptersPanelContent(selectedTabId, panelState, onSelectionStateChange, dragModifier)
                },
                translationTaskPanelContent = {
                    ComposeTranslationTaskPanelContent(
                        viewModel = viewModel,
                        modifier = Modifier.fillMaxSize(),
                        showTitle = false,
                    )
                },
                callbacks = chromeCallbacks.copy(
                    onZoomIn = ::onZoomIn,
                    onZoomOut = ::onZoomOut,
                    onMessageExpired = ::hideMessage,
                    onEInkRefreshConsumed = ::consumeEInkRefresh,
                    onMessageAction = ::performMessageAction,
                    onMessageSecondaryAction = ::performMessageSecondaryAction,
                    options = chromeCallbacks.options.copy(
                        onDismiss = ::hideOptions,
                        onTranslationGlossary = ::showGlossary,
                    ),
                    onOptionsDestinationChanged = { activeOptionsDestination = it },
                    onOptionsSettingsTabChanged = { activeOptionsSettingsTab = it },
                    onPrimaryDestination = { destination ->
                        when {
                            destination == org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.DISPLAY &&
                                chromeState.options.visible -> hideOptions()
                            destination == org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination.TOOLS &&
                                chromeState.toolsVisible -> hideTools()
                            else -> chromeCallbacks.onPrimaryDestination(destination)
                        }
                    },
                ),
            ) {
                ComposeReaderScreenRoot(
                    activePageKey = currentPageKey,
                    viewModel = viewModel,
                    imageLoader = imagePipeline.imageLoader,
                    imagePipeline = imagePipeline,
                    requestedPageKey = requestedPageKey,
                    requestedPageSmooth = requestedPositionSmooth,
                    onPageRequestInterrupted = { requestedPageKey = null },
                    onRegisterPagedPanHandler = ::registerPagedPanHandler,
                    webtoonScrollRequest = scrollRequest,
                    webtoonPageTurnRequest = webtoonPageTurnRequest,
                    zoomCommand = zoomCommand,
                    webtoonZoomCommand = webtoonZoomCommand,
                    animationsEnabled = !chromeState.eInkModeEnabled,
                    isDoublePage = isDoublePage,
                    layoutGeneration = readerLayoutGeneration,
                    smartZoomModel = smartZoomModel,
                    pageOverlay = {
                        systemStatus?.let {
                            ReaderPageInfoBar(
                                state = chromeState.infoBar,
                                controlsVisible = chromeState.controlsVisible,
                                systemStatus = it,
                                animationsEnabled = !chromeState.eInkModeEnabled,
                            )
                        }
                    },
                    shouldAcceptReaderPosition = { position -> shouldAcceptPosition(position) },
                    shouldAcceptReaderPageKey = { pageKey -> shouldAcceptPageKey(pageKey) },
                    onShowErrorDetails = errorHost::showReaderErrorDetails,
                    onRetryError = errorHost::resolveReaderError,
                    resolveErrorStringId = errorHost::getReaderErrorActionStringId,
                    onReaderPositionChanged = positionChanged@ { position, internalScroll ->
                        val pendingPosition = resolveRequestedPosition()
                        val statePosition = resolveReaderInitialPagePosition(
                            viewModel.content.value.pages,
                            viewModel.getCurrentState(),
                        )
                        if (pendingPosition == null && currentPageKey == null && position != statePosition) {
                            Log.d(
                                READER_DEBUG_TAG,
                                "Ignore stale initial page callback position=$position statePosition=$statePosition " +
                                    "state=${viewModel.getCurrentState()}",
                            )
                            return@positionChanged
                        }
                        Log.d(
                            READER_DEBUG_TAG,
                            "positionCallback mode=$readerMode double=$isDoublePage position=$position " +
                                "pending=$pendingPosition currentKey=$currentPageKey state=${viewModel.getCurrentState()} " +
                                "pages=${viewModel.content.value.pages.size}",
                        )
                        if (!shouldAcceptReaderPosition(position, pendingPosition, allowAdjacent = isDoublePage)) {
                            Log.d(
                                READER_DEBUG_TAG,
                                "Ignore transitional page callback position=$position pending=$pendingPosition",
                            )
                            return@positionChanged
                        }
                        currentPageKey = viewModel.content.value.pages.getOrNull(position)?.readerKey
                        currentInternalScroll = internalScroll
                        if (
                            pendingPosition != null &&
                                shouldAcceptReaderPosition(position, pendingPosition, allowAdjacent = isDoublePage)
                        ) {
                            requestedPageKey = null
                        }
                    },
                    onReaderPageKeyChanged = { pageKey, internalScroll ->
                        currentPageKey = pageKey
                        currentInternalScroll = internalScroll
                        val pendingPageKey = requestedPageKey
                        if (pageKey == pendingPageKey) {
                            requestedPageKey = null
                        }
                    },
                    onReaderInternalScrollChanged = { pageKey, internalScroll ->
                        if (pageKey == currentPageKey) {
                            currentInternalScroll = internalScroll
                        }
                    },
                    onReaderInteraction = chromeCallbacks.onReaderInteraction,
                    onGridTap = chromeCallbacks.onGridTap,
                    onGridLongTap = chromeCallbacks.onGridLongTap,
                )
                SuperResolutionIndicator()
            }
            selectionDialog?.let { state ->
                ComposeReaderSelectionDialog(state = state, onDismiss = ::hideSelectionDialog)
            }
            if (!org.skepsun.kototoro.core.edition.EditionProfile.isPure) {
                glossaryBook?.let { book ->
                    val glossary: BookGlossaryViewModel = hiltViewModel()
                    BookGlossarySheet(
                        book = book,
                        viewModel = glossary,
                        onSearchText = { glossary.searchText(viewModel.getCurrentChapterPages().orEmpty().map { it.id }) },
                        onRetranslatePage = chromeCallbacks.options.onRetranslatePage,
                        onRetranslateChapter = chromeCallbacks.options.onRetranslateChapter,
                        onDismiss = { glossaryBook = null },
                    )
                }
            }
        }
    }

    @Composable
    private fun SuperResolutionIndicator() {
        val settings by viewModel.readerSettingsProducer.collectAsStateWithLifecycle()
        if (!settings.isSuperResolutionEnabled) return
        val pages = viewModel.content.collectAsStateWithLifecycle().value.pages
        val primary = resolveActivePageKey(pages) ?: return
        val pageKeys = remember(pages) { pages.mapTo(HashSet()) { it.readerKey } }
        if (primary !in pageKeys) return
        val companion = if (isDoublePage) {
            val widePages by viewModel.widePageIdsFlow.collectAsStateWithLifecycle()
            remember(primary, pages, widePages, settings.isReaderDoubleCoverPage) {
                resolveSpreadCompanionPageKey(primary, pages)
            }
        } else null
        val revision by imagePipeline.cacheRevision.collectAsStateWithLifecycle()
        val enhanced = remember(primary, companion, revision) {
            imagePipeline.isSpreadEnhanced(primary, companion)
        }
        if (!enhanced) return

        val description = stringResource(R.string.reader_super_resolution)
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 34.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Box(
                Modifier.size(11.dp)
                    .background(Color(0xFF16D875), CircleShape)
                    .border(1.dp, Color(0xFF16482E), CircleShape)
                    .semantics { contentDescription = description },
            )
        }
    }

    fun updateConfiguration(mode: ReaderMode, doublePage: Boolean) {
        applyReaderLayout(mode, doublePage)
    }

    fun setDoublePageEnabled(enabled: Boolean) {
        val effectiveMode = viewModel.readerMode.value ?: readerMode
        val state = viewModel.getCurrentState()
        if (readerMode == effectiveMode && isDoublePage == enabled && currentPageKey == null &&
            state != null && state != lastLayoutAnchor
        ) {
            requestPagePosition(resolveReaderInitialPagePosition(viewModel.content.value.pages, state), smooth = false)
            lastLayoutAnchor = state
            layoutGeneration++
            Log.d(READER_DEBUG_TAG, "resyncReaderLayout state=$state requestedKey=$requestedPageKey generation=$layoutGeneration")
            return
        }
        applyReaderLayout(effectiveMode, enabled)
    }

    private fun applyReaderLayout(mode: ReaderMode, doublePage: Boolean) {
        val nextDoublePage = doublePage && mode.isPaged && mode != ReaderMode.VERTICAL
        if (readerMode == mode && isDoublePage == nextDoublePage) return
        val anchorPosition = resolveCurrentPosition()
        val anchorState = getCurrentState()
        Log.d(
            READER_DEBUG_TAG,
            "applyReaderLayout from=$readerMode/$isDoublePage to=$mode/$nextDoublePage " +
                "anchorPosition=$anchorPosition anchorState=$anchorState currentKey=$currentPageKey " +
                "requestedKey=$requestedPageKey contentState=${viewModel.getCurrentState()}",
        )
        if (readerMode.isContinuous && mode.isPaged) {
            webtoonPageTurnRequest = null
            cumulativeWebtoonPageTurnDelta = 0L
        }
        if (anchorState != null) {
            lastLayoutAnchor = anchorState
            requestPagePosition(anchorPosition, smooth = false)
        }
        readerMode = mode
        isDoublePage = nextDoublePage
        pageMetricsStore.invalidateDisplayed()
        layoutGeneration++
    }

    fun setChromeEnabled(enabled: Boolean) {
        isChromeEnabled = enabled
        chromeState = chromeState.copy(controlsVisible = enabled && areControlsVisible)
    }

    fun setControlsVisible(visible: Boolean) {
        areControlsVisible = visible
        chromeState = chromeState.copy(controlsVisible = isChromeEnabled && visible)
    }

    fun setLoadingVisible(visible: Boolean) {
        chromeState = chromeState.copy(loadingVisible = visible)
    }

    fun setTitle(title: String, subtitle: String) {
        chromeState = chromeState.copy(title = title, subtitle = subtitle)
    }

    fun setZoomVisible(visible: Boolean) {
        chromeState = chromeState.copy(zoomVisible = visible)
    }

    fun setEInkModeEnabled(enabled: Boolean) {
        chromeState = chromeState.copy(
            eInkModeEnabled = enabled,
            eInkRefresh = chromeState.eInkRefresh.takeIf { enabled },
        )
    }

    fun clearEInkRefresh() {
        chromeState = chromeState.copy(eInkRefresh = null)
    }

    fun showEInkRefresh(durationMillis: Int, colorArgb: Int) {
        chromeState = chromeState.copy(
            eInkRefresh = ReaderEInkRefresh(
                id = ++nextEInkRefreshId,
                durationMillis = durationMillis,
                colorArgb = colorArgb,
            ),
        )
    }

    private fun consumeEInkRefresh(id: Long) {
        if (chromeState.eInkRefresh?.id == id) {
            clearEInkRefresh()
        }
    }

    fun updateInfoBar(transform: ReaderInfoBarState.() -> ReaderInfoBarState) {
        chromeState = chromeState.copy(infoBar = chromeState.infoBar.transform())
    }

    fun showGlossary(book: GlossaryBook? = viewModel.glossaryBook()) {
        if (org.skepsun.kototoro.core.edition.EditionProfile.isPure) return
        glossaryBook = book
    }

    fun showMessage(
        text: CharSequence,
        durationMillis: Long? = null,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        secondaryActionLabel: String? = null,
        onSecondaryAction: (() -> Unit)? = null,
        savedFileName: String? = null,
        isRequest: Boolean = false,
    ) {
        messageAction = onAction
        messageSecondaryAction = onSecondaryAction
        chromeState = chromeState.copy(
            message = ReaderMessage(
                id = ++nextMessageId,
                text = text.toString(),
                durationMillis = durationMillis,
                actionLabel = actionLabel,
                secondaryActionLabel = secondaryActionLabel,
                savedFileName = savedFileName,
                isRequest = isRequest,
            ),
        )
    }

    fun hideMessage(id: Long? = null) {
        if (id == null || chromeState.message?.id == id) {
            messageAction = null
            messageSecondaryAction = null
            chromeState = chromeState.copy(message = null)
        }
    }

    private fun performMessageSecondaryAction() {
        val action = messageSecondaryAction
        hideMessage()
        action?.invoke()
    }

    private fun performMessageAction() {
        val action = messageAction
        hideMessage()
        action?.invoke()
    }

    fun updateAutoScroll(transform: ReaderAutoScrollUiState.() -> ReaderAutoScrollUiState) {
        chromeState = chromeState.copy(autoScroll = chromeState.autoScroll.transform())
    }

    fun showAutoScroll() {
        cancelAppearancePreviewWork()
        chromeState = chromeState.copy(
            autoScroll = chromeState.autoScroll.copy(visible = true),
            options = chromeState.options.copy(visible = false),
            toolsVisible = false,
            chaptersVisible = false,
        )
    }

    fun toggleAutoScroll() {
        if (chromeState.autoScroll.visible) {
            updateAutoScroll { copy(visible = false) }
        } else {
            showAutoScroll()
        }
    }

    fun setReverseDoubleTapDrag(reversed: Boolean) {
        chromeState = chromeState.copy(reverseDoubleTapDrag = reversed)
    }

    fun setKeepBackInImmersive(enabled: Boolean) {
        chromeState = chromeState.copy(keepBackInImmersive = enabled)
    }

    fun setProgressVisible(visible: Boolean) {
        chromeState = chromeState.copy(progressVisible = visible)
    }

    fun setSideProgressSettings(settings: ReaderSideProgressSettings) {
        chromeState = chromeState.copy(sideProgress = settings)
    }

    fun updateActions(transform: ReaderActionsUiState.() -> ReaderActionsUiState) {
        chromeState = chromeState.copy(actions = chromeState.actions.transform())
    }

    fun updateChapterPanel(transform: ReaderChapterPanelUiState.() -> ReaderChapterPanelUiState) {
        chromeState = chromeState.copy(chapterPanel = chromeState.chapterPanel.transform())
    }

    fun toggleChapterSearch() {
        val nextVisible = !chromeState.chapterPanel.searchVisible
        updateChapterPanel { copy(searchVisible = nextVisible) }
        if (!nextVisible) viewModel.performChapterSearch(null)
    }

    fun selectChaptersTab(tabId: Int) {
        chaptersTabId = tabId
        if (tabId != DETAILS_TAB_CHAPTERS) {
            updateChapterPanel { copy(searchVisible = false) }
            viewModel.performChapterSearch(null)
        }
    }

    private fun resolveCachedAppearancePreview(pageKey: Long?): AppearancePreviewUris =
        AppearancePreviewUris(
            originalUri = imagePipeline.cachedOriginalUri(pageKey)?.toString(),
            processedUri = imagePipeline.cachedDisplayUri(pageKey)?.toString(),
        )

    private suspend fun resolveVerifiedAppearancePreview(pageKey: Long): AppearancePreviewUris =
        resolveAppearancePreviewUris(
            verifiedOriginalUri = imagePipeline.resolveAvailableOriginalUri(pageKey)?.toString(),
            cachedDisplayUri = imagePipeline.cachedDisplayUri(pageKey)?.toString(),
            terminal = null,
        )

    fun showOptions(state: ComposeReaderOptionsState) {
        activeOptionsDestination = state.initialDestination
        activeOptionsSettingsTab = state.initialSettingsTab
        appearanceRefreshJob?.cancel()
        appearancePreviewRequestId++
        failedPreviewPageKey = null
        val pages = viewModel.content.value.pages
        val activeKey = resolveActivePageKey(pages)
        val companionKey = resolveSpreadCompanionPageKey(activeKey, pages)
        appearancePreviewOwnerPageKey = activeKey
        val resolved = resolveCachedAppearancePreview(activeKey)
        val resolution = pageMetricsStore.resolve(
            primaryPageKey = activeKey,
            secondaryPageKey = companionKey,
            authoritativeOriginalSize = imagePipeline.cachedSourceDimensions(activeKey),
            secondaryAuthoritativeOriginalSize = imagePipeline.cachedSourceDimensions(companionKey),
        )
        chromeState = chromeState.copy(
            options = state.copy(
                visible = true,
                appearancePreviewOriginalUri = resolved.originalUri,
                appearancePreviewProcessedUri = resolved.processedUri,
                appearancePreviewLoading = activeKey != null && !resolved.hasAnyUri,
                pageResolution = resolution,
            ),
            autoScroll = chromeState.autoScroll.copy(visible = false),
            toolsVisible = false,
            chaptersVisible = false,
        )
    }

    internal suspend fun syncAppearancePreview(
        activePageKey: Long?,
        contentPages: List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> = viewModel.content.value.pages,
    ) {
        if (!chromeState.options.visible) return
        if (activePageKey == null) {
            if (appearancePreviewOwnerPageKey != null ||
                chromeState.options.appearancePreviewOriginalUri != null ||
                chromeState.options.appearancePreviewProcessedUri != null ||
                chromeState.options.appearancePreviewLoading
            ) {
                appearanceRefreshJob?.cancel()
                appearancePreviewRequestId++
                appearancePreviewOwnerPageKey = null
                failedPreviewPageKey = null
                updateOptions {
                    copy(
                        appearancePreviewOriginalUri = null,
                        appearancePreviewProcessedUri = null,
                        appearancePreviewLoading = false,
                    )
                }
            }
            return
        }
        val pageChanged = appearancePreviewOwnerPageKey != activePageKey
        if (!pageChanged && appearanceRefreshJob?.isActive == true) {
            // refreshAppearancePreview() invalidates the display state, which bumps cacheRevision and
            // re-runs this sync. The in-flight refresh owns the preview: resolving now would publish the
            // cleared display (processed = null, loading = false) and briefly show the original as Result.
            return
        }
        if (pageChanged) {
            appearanceRefreshJob?.cancel()
            appearancePreviewRequestId++
            appearancePreviewOwnerPageKey = activePageKey
            failedPreviewPageKey = null
            val quickCached = resolveCachedAppearancePreview(activePageKey)
            updateOptions {
                copy(
                    appearancePreviewOriginalUri = quickCached.originalUri,
                    appearancePreviewProcessedUri = quickCached.processedUri,
                    appearancePreviewLoading = !quickCached.hasAnyUri,
                )
            }
        }
        val verifyRequestId = appearancePreviewRequestId
        val verified = resolveVerifiedAppearancePreview(activePageKey)
        if (
            !chromeState.options.visible ||
            verifyRequestId != appearancePreviewRequestId ||
            appearancePreviewOwnerPageKey != activePageKey ||
            resolveActivePageKey() != activePageKey
        ) {
            return
        }
        if (verified.hasAnyUri) {
            if (
                chromeState.options.appearancePreviewOriginalUri != verified.originalUri ||
                chromeState.options.appearancePreviewProcessedUri != verified.processedUri ||
                chromeState.options.appearancePreviewLoading
            ) {
                updateOptions {
                    copy(
                        appearancePreviewOriginalUri = verified.originalUri,
                        appearancePreviewProcessedUri = verified.processedUri,
                        appearancePreviewLoading = false,
                    )
                }
            }
            return
        }
        if (pageChanged) {
            updateOptions {
                copy(
                    appearancePreviewOriginalUri = null,
                    appearancePreviewProcessedUri = null,
                    appearancePreviewLoading = true,
                )
            }
        }
        if (failedPreviewPageKey == activePageKey) {
            updateOptions { copy(appearancePreviewLoading = false) }
            return
        }
        val activePage = contentPages.firstOrNull { it.readerKey == activePageKey } ?: run {
            updateOptions { copy(appearancePreviewLoading = false) }
            return
        }
        val requestId = ++appearancePreviewRequestId
        updateOptions { copy(appearancePreviewLoading = true) }
        val terminal = awaitAppearancePreviewImageState(imagePipeline.observe(activePage, force = false))
        if (
            !chromeState.options.visible ||
            requestId != appearancePreviewRequestId ||
            appearancePreviewOwnerPageKey != activePageKey ||
            resolveActivePageKey() != activePageKey
        ) {
            return
        }
        applyTerminalAppearancePreview(activePageKey, requestId, terminal)
    }

    private suspend fun applyTerminalAppearancePreview(
        pageKey: Long,
        requestId: Long,
        terminal: ComposeReaderImageState?,
    ) {
        val verifiedOriginal = terminal?.let { imagePipeline.resolveAvailableOriginalUri(pageKey)?.toString() }
        if (
            !chromeState.options.visible ||
            requestId != appearancePreviewRequestId ||
            appearancePreviewOwnerPageKey != pageKey ||
            resolveActivePageKey() != pageKey
        ) {
            return
        }
        failedPreviewPageKey = if (terminal is ComposeReaderImageState.Failed) pageKey else null
        val cachedDisplay = imagePipeline.cachedDisplayUri(pageKey)?.toString()
        updateOptions {
            applyAppearancePreviewImageState(
                result = terminal,
                verifiedOriginalUri = verifiedOriginal,
                cachedDisplayUri = cachedDisplay,
            )
        }
    }

    private fun resolveActivePageKey(pages: List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> = viewModel.content.value.pages): Long? {
        return currentPageKey ?: pages.getOrNull(resolveCurrentPosition())?.readerKey
    }

    private fun resolveSpreadCompanionPageKey(
        primaryKey: Long?,
        pages: List<org.skepsun.kototoro.reader.ui.pager.ReaderPage> = viewModel.content.value.pages,
    ): Long? {
        if (!isDoublePage || primaryKey == null) return null
        if (pages.isEmpty()) return null
        val displayItems = buildDoublePageDisplayItems(
            pages = pages,
            coverPage = viewModel.readerSettingsProducer.value.isReaderDoubleCoverPage,
        )
        val spreadModel = DoublePageSpreadModel.create(displayItems, viewModel.widePageIdsFlow.value)
        val displayPos = displayItems.indexOfFirst { it.page?.readerKey == primaryKey }
        if (displayPos < 0) return null
        val spread = spreadModel.spreads.getOrNull(spreadModel.spreadIndexForPage(displayPos)) ?: return null
        return spread.positions
            .mapNotNull { displayItems[it].page?.readerKey }
            .firstOrNull { it != primaryKey }
    }

    fun refreshAppearancePreview() {
        val activeKey = resolveActivePageKey() ?: return
        val page = viewModel.content.value.pages.firstOrNull { it.readerKey == activeKey } ?: return
        appearanceRefreshJob?.cancel()
        val pageChanged = appearancePreviewOwnerPageKey != activeKey
        appearancePreviewOwnerPageKey = activeKey
        val requestId = ++appearancePreviewRequestId
        failedPreviewPageKey = null
        imagePipeline.invalidateDisplayState(page.readerKey)
        val cachedOriginal = imagePipeline.cachedOriginalUri(activeKey)?.toString()
        updateOptions {
            copy(
                appearancePreviewOriginalUri = cachedOriginal,
                appearancePreviewProcessedUri = if (pageChanged) null else appearancePreviewProcessedUri,
                appearancePreviewLoading = true,
            )
        }
        appearanceRefreshJob = lifecycleOwner.lifecycleScope.launch {
            val result = awaitAppearancePreviewImageState(imagePipeline.observe(page, force = false))
            if (
                !chromeState.options.visible ||
                requestId != appearancePreviewRequestId ||
                appearancePreviewOwnerPageKey != page.readerKey ||
                resolveActivePageKey() != page.readerKey
            ) {
                return@launch
            }
            applyTerminalAppearancePreview(page.readerKey, requestId, result)
            syncPageSourceDimensions(page.readerKey)
        }
    }

    internal suspend fun syncPageSourceDimensions(
        primaryPageKey: Long?,
        companionPageKey: Long? = null,
    ) {
        if (!chromeState.options.visible) return
        primaryPageKey?.let { resolveSourceDimensionsForPage(it) }
        companionPageKey?.takeIf { it != primaryPageKey }?.let { resolveSourceDimensionsForPage(it) }
    }

    private suspend fun resolveSourceDimensionsForPage(pageKey: Long) {
        imagePipeline.cachedSourceDimensions(pageKey)?.let { cachedSize ->
            pageMetricsStore.recordAuthoritativeOriginal(pageKey, cachedSize)
            return
        }
        val availableOriginal = imagePipeline.resolveAvailableOriginalUri(pageKey)
        if (availableOriginal != null) {
            val probed = imagePipeline.resolveSourceDimensions(pageKey)
            if (probed != null) {
                pageMetricsStore.recordAuthoritativeOriginal(pageKey, probed)
            } else {
                pageMetricsStore.markOriginalUnavailable(pageKey)
            }
        } else if (
            imagePipeline.cachedDisplayUri(pageKey) != null ||
            failedPreviewPageKey == pageKey
        ) {
            pageMetricsStore.markOriginalUnavailable(pageKey)
        }
    }

    @VisibleForTesting
    internal val pageMetricsStoreForTest: ReaderPageMetricsStore
        get() = pageMetricsStore

    @VisibleForTesting
    internal fun resolveLivePageResolutionForTest(
        primaryPageKey: Long?,
        companionPageKey: Long? = null,
    ): ReaderPageResolutionInfo? = pageMetricsStore.resolve(
        primaryPageKey = primaryPageKey,
        secondaryPageKey = companionPageKey,
        authoritativeOriginalSize = imagePipeline.cachedSourceDimensions(primaryPageKey),
        secondaryAuthoritativeOriginalSize = imagePipeline.cachedSourceDimensions(companionPageKey),
    )

    @VisibleForTesting
    internal suspend fun awaitAppearanceRefreshForTest() {
        appearanceRefreshJob?.join()
    }

    fun showTools() {
        cancelAppearancePreviewWork()
        chromeState = chromeState.copy(
            options = chromeState.options.copy(visible = false),
            autoScroll = chromeState.autoScroll.copy(visible = false),
            toolsVisible = true,
            chaptersVisible = false,
        )
    }

    fun showSelectionDialog(
        title: String,
        entries: List<String>,
        selectedIndex: Int? = null,
        onSelected: (Int) -> Unit,
    ) {
        selectionDialog = ReaderSelectionDialogState(
            title = title,
            entries = entries,
            selectedIndex = selectedIndex,
            onSelected = { index ->
                hideSelectionDialog()
                onSelected(index)
            },
        )
    }

    private fun hideSelectionDialog() {
        selectionDialog = null
    }

    fun closeExpandedPanel(): Boolean {
        return when {
            chromeState.options.visible -> {
                hideOptions()
                true
            }
            chromeState.toolsVisible -> {
                hideTools()
                true
            }
            chromeState.chaptersVisible -> {
                hideChapters()
                true
            }
            chromeState.autoScroll.visible -> {
                updateAutoScroll { copy(visible = false) }
                true
            }
            else -> false
        }
    }

    fun closeChrome(): Boolean {
        val isVisible = chromeState.controlsVisible ||
            chromeState.options.visible ||
            chromeState.toolsVisible ||
            chromeState.chaptersVisible ||
            chromeState.autoScroll.visible
        if (!isVisible) return false
        cancelAppearancePreviewWork()
        resetChapterSearch()
        areControlsVisible = false
        chromeState = chromeState.copy(
            controlsVisible = false,
            options = chromeState.options.copy(visible = false),
            toolsVisible = false,
            chaptersVisible = false,
            autoScroll = chromeState.autoScroll.copy(visible = false),
        )
        return true
    }

    val isChromeControlsVisible: Boolean
        get() = chromeState.controlsVisible

    val isChromeVisible: Boolean
        get() = chromeState.controlsVisible || chromeState.options.visible || chromeState.toolsVisible ||
            chromeState.chaptersVisible || chromeState.autoScroll.visible

    fun toggleChapters(defaultTab: Int = DETAILS_TAB_CHAPTERS) {
        chromeState = if (chromeState.chaptersVisible) {
            chromeState.copy(chaptersVisible = false)
        } else {
            cancelAppearancePreviewWork()
            chaptersTabId = defaultTab
            chromeState.copy(
                chaptersVisible = true,
                options = chromeState.options.copy(visible = false),
                autoScroll = chromeState.autoScroll.copy(visible = false),
                toolsVisible = false,
            )
        }
    }

    private fun resetChapterSearch() {
        if (chromeState.chapterPanel.searchVisible) {
            updateChapterPanel { copy(searchVisible = false) }
            viewModel.performChapterSearch(null)
        }
    }

    fun hideChapters() {
        resetChapterSearch()
        chromeState = chromeState.copy(chaptersVisible = false)
    }

    private fun hideTools() {
        chromeState = chromeState.copy(toolsVisible = false)
    }

    fun updateOptions(transform: ComposeReaderOptionsState.() -> ComposeReaderOptionsState) {
        chromeState = chromeState.copy(options = chromeState.options.transform())
    }

    private fun cancelAppearancePreviewWork() {
        appearanceRefreshJob?.cancel()
        appearanceRefreshJob = null
        appearancePreviewRequestId++
        appearancePreviewOwnerPageKey = null
    }

    private fun hideOptions() {
        cancelAppearancePreviewWork()
        resetChapterSearch()
        chromeState = chromeState.copy(options = chromeState.options.copy(visible = false))
    }

    fun closeOptions(): Boolean {
        if (!chromeState.options.visible) return false
        hideOptions()
        return true
    }

    override val isReaderResumed: Boolean
        get() = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    override fun switchPageBy(delta: Int) {
        if (readerMode.isContinuous) {
            // A continuous page turn is a viewport-sized scroll; image boundaries are not
            // meaningful page boundaries when source images have different sizes.
            cumulativeWebtoonPageTurnDelta += delta
            webtoonPageTurnRequest = ComposeWebtoonPageTurnRequest(
                id = ++nextCommandId,
                delta = delta,
                cumulativeDelta = cumulativeWebtoonPageTurnDelta,
            )
            return
        }
        if (delta != 0 &&
            viewModel.readerSettingsProducer.value.isReaderPanBeforePageTurnEnabled &&
            requestedPageKey == null &&
            pagedPanTurnHandler?.invoke(delta) == true
        ) {
            return
        }
        val pages = viewModel.content.value.pages
        val basePosition = resolvePageNavigationBasePosition(
            pageKeys = pages.map { it.readerKey },
            requestedPageKey = requestedPageKey,
            settledPosition = resolveCurrentPosition(),
        )
        val targetPosition = if (isDoublePage) {
            resolveDoublePageNavigationTarget(
                displayItems = buildDoublePageDisplayItems(
                    pages = pages,
                    coverPage = viewModel.readerSettingsProducer.value.isReaderDoubleCoverPage,
                ),
                currentPosition = basePosition,
                delta = delta,
                widePageIds = viewModel.widePageIdsFlow.value,
            ) ?: return
        } else {
            resolvePageNavigationTarget(basePosition, delta, pageStep = 1)
        }
        if (targetPosition !in pages.indices) {
            requestedPageKey = null
            viewModel.switchChapterBy(delta.sign, openLastPage = delta < 0)
            return
        }
        switchPageTo(
            position = targetPosition,
            smooth = true,
        )
    }

    override fun switchPageTo(position: Int, smooth: Boolean) {
        requestPagePosition(position, smooth)
    }

    override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
        if (!readerMode.isContinuous) return false
        cumulativeScrollDelta += delta
        scrollRequest = ComposeReaderScrollRequest(++nextCommandId, delta, cumulativeScrollDelta, smooth)
        return true
    }

    override fun getCurrentState(): ReaderState? {
        val page = viewModel.content.value.pages.getOrNull(resolveCurrentPosition())
            ?: return viewModel.getCurrentState()
        return ReaderState(page.chapterId, page.index, currentInternalScroll)
    }

    private fun resolveCurrentPosition(): Int {
        val pages = viewModel.content.value.pages
        return resolveReaderCurrentPagePosition(pages, currentPageKey, viewModel.getCurrentState())
    }

    private fun shouldAcceptPosition(position: Int): Boolean {
        val pendingPosition = resolveRequestedPosition()
        if (!shouldAcceptReaderPosition(position, pendingPosition)) return false
        if (pendingPosition == null && currentPageKey == null) {
            val statePosition = resolveReaderInitialPagePosition(
                viewModel.content.value.pages,
                viewModel.getCurrentState(),
            )
            return position == statePosition
        }
        return true
    }

    private fun shouldAcceptPageKey(pageKey: Long): Boolean {
        val pages = viewModel.content.value.pages
        val initialPageKey = viewModel.getCurrentState()?.let { state ->
            pages.firstOrNull { it.chapterId == state.chapterId && it.index == state.page }?.readerKey
        }
        return shouldAcceptReaderPageKey(
            pageKeys = pages.map { it.readerKey },
            pageKey = pageKey,
            requestedPageKey = requestedPageKey,
            currentPageKey = currentPageKey,
            initialPageKey = initialPageKey,
        )
    }

    private fun resolveRequestedPosition(): Int? {
        return resolvePageKeyPosition(
            pageKeys = viewModel.content.value.pages.map { it.readerKey },
            pageKey = requestedPageKey,
        )
    }

    private fun requestPagePosition(position: Int, smooth: Boolean) {
        val page = viewModel.content.value.pages.getOrNull(position) ?: return
        requestedPageKey = page.readerKey
        requestedPositionSmooth = smooth
    }

    override fun onZoomIn() = issueZoomCommand(1.1f)

    override fun onZoomOut() = issueZoomCommand(0.9f)

    private fun issueZoomCommand(factor: Float) {
        if (readerMode.isContinuous) {
            webtoonZoomCommand = ComposeWebtoonZoomCommand(++nextCommandId, factor)
            return
        }
        val page = viewModel.content.value.pages.getOrNull(resolveCurrentPosition()) ?: return
        zoomCommand = ComposeReaderZoomCommand(++nextCommandId, page.readerKey, factor)
    }

    private companion object {
        const val READER_DEBUG_TAG = "ReaderDebug"
    }
}

internal fun shouldAcceptReaderPosition(
    position: Int,
    requestedPosition: Int?,
    allowAdjacent: Boolean = false,
): Boolean {
    // A double-page settled callback reports the selected page in the spread,
    // which can be the neighbour of the requested anchor (usually the lower
    // page). Accept that callback so the transition request cannot remain
    // pending forever and block all later page callbacks.
    return requestedPosition == null || position == requestedPosition ||
        (allowAdjacent && kotlin.math.abs(position - requestedPosition) == 1)
}

internal fun shouldAcceptReaderPageKey(
    pageKeys: List<Long>,
    pageKey: Long,
    requestedPageKey: Long?,
    currentPageKey: Long?,
    initialPageKey: Long?,
): Boolean {
    val position = pageKeys.indexOf(pageKey)
    if (position < 0) return false
    if (requestedPageKey != null) {
        return pageKey == requestedPageKey
    }
    return currentPageKey != null || pageKey == initialPageKey
}

internal fun resolvePageKeyPosition(pageKeys: List<Long>, pageKey: Long?): Int? {
    if (pageKey == null) return null
    return pageKeys.indexOf(pageKey).takeIf { it >= 0 }
}

internal fun resolvePageNavigationBasePosition(
    pageKeys: List<Long>,
    requestedPageKey: Long?,
    settledPosition: Int,
): Int = resolvePageKeyPosition(pageKeys, requestedPageKey) ?: settledPosition

internal suspend fun awaitAppearancePreviewImageState(
    states: Flow<ComposeReaderImageState>,
): ComposeReaderImageState? = states.firstOrNull {
    it is ComposeReaderImageState.OriginalReady ||
        it is ComposeReaderImageState.EnhancedReady ||
        it is ComposeReaderImageState.Failed
}

internal data class AppearancePreviewUris(
    val originalUri: String?,
    val processedUri: String?,
) {
    val hasAnyUri: Boolean
        get() = originalUri != null || processedUri != null
}

/**
 * The Original cell only ever shows a source verified to still exist on disk; an evicted source
 * shows "Original unavailable" instead of an unverified or enhanced URI standing in for it.
 */
internal fun resolveAppearancePreviewUris(
    verifiedOriginalUri: String?,
    cachedDisplayUri: String?,
    terminal: ComposeReaderImageState?,
): AppearancePreviewUris {
    if (verifiedOriginalUri != null || cachedDisplayUri != null) {
        return AppearancePreviewUris(verifiedOriginalUri, cachedDisplayUri)
    }
    return when (terminal) {
        is ComposeReaderImageState.OriginalReady -> {
            val uri = terminal.original.toString()
            AppearancePreviewUris(originalUri = uri, processedUri = uri)
        }
        // Never substitute an unverified EnhancedReady.original or the enhanced URI as Original.
        is ComposeReaderImageState.EnhancedReady -> AppearancePreviewUris(
            originalUri = null,
            processedUri = terminal.enhanced.toString(),
        )
        else -> AppearancePreviewUris(originalUri = null, processedUri = null)
    }
}

/**
 * Applies a terminal preview state. A `null` terminal means the stream completed without a terminal
 * state (e.g. the request was superseded): only the loading flag is cleared and nothing is marked failed.
 */
internal fun ComposeReaderOptionsState.applyAppearancePreviewImageState(
    result: ComposeReaderImageState?,
    verifiedOriginalUri: String? = null,
    cachedDisplayUri: String? = null,
): ComposeReaderOptionsState {
    if (result == null) return copy(appearancePreviewLoading = false)
    val resolved = resolveAppearancePreviewUris(verifiedOriginalUri, cachedDisplayUri, result)
    return copy(
        appearancePreviewOriginalUri = resolved.originalUri,
        appearancePreviewProcessedUri = resolved.processedUri,
        appearancePreviewLoading = false,
    )
}
