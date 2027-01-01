package org.skepsun.kototoro.reader.ui.compose

import org.skepsun.kototoro.reader.domain.getBackgroundTint
import org.skepsun.kototoro.core.prefs.isLight
import android.util.Log
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderAnimation
import org.skepsun.kototoro.core.util.ext.isAnimationsEnabled
import org.skepsun.kototoro.reader.ui.ReaderViewModel
import org.skepsun.kototoro.reader.domain.TapGridArea
import org.skepsun.kototoro.reader.ui.resolveVisiblePageSelection
import org.skepsun.kototoro.reader.ui.resolveReaderInitialPagePosition
import org.skepsun.kototoro.reader.ui.resolveReaderRestoredState
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.reader.core.SceneReadingDirection
import org.skepsun.kototoro.reader.ui.config.resolveSceneLayoutMode
import org.skepsun.kototoro.reader.ui.config.resolveSceneReaderEnabled
import org.skepsun.kototoro.reader.ui.config.resolveSceneReadingDirection

/**
 * Reader Compose entry point. ReaderViewModel remains the only owner of chapter,
 * position, boundary-loading, and persisted progress state.
 */
@Composable
fun ComposeReaderScreenRoot(
    viewModel: ReaderViewModel,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    requestedPageKey: Long? = null,
    activePageKey: Long? = null,
    requestedPageSmooth: Boolean = false,
    onPageRequestInterrupted: () -> Unit = {},
    onRegisterPagedPanHandler: ((Int) -> Boolean) -> (() -> Unit) = { {} },
    webtoonScrollRequest: ComposeReaderScrollRequest? = null,
    webtoonPageTurnRequest: ComposeWebtoonPageTurnRequest? = null,
    zoomCommand: ComposeReaderZoomCommand? = null,
    webtoonZoomCommand: ComposeWebtoonZoomCommand? = null,
    animationsEnabled: Boolean = true,
    isDoublePage: Boolean = false,
    layoutGeneration: Int = 0,
    smartZoomModel: SmartZoomModel? = null,
    pageOverlay: @Composable BoxScope.() -> Unit = {},
    shouldAcceptReaderPosition: (Int) -> Boolean = { true },
    shouldAcceptReaderPageKey: (Long) -> Boolean = { true },
    onShowErrorDetails: (Throwable, String?) -> Unit = { _, _ -> },
    onRetryError: (Throwable, retry: () -> Unit) -> Unit = { _, retry -> retry() },
    resolveErrorStringId: (Throwable) -> Int = ExceptionResolver::getResolveStringId,
    onReaderPositionChanged: (position: Int, internalScroll: Int) -> Unit = { _, _ -> },
    onReaderPageKeyChanged: (pageKey: Long, internalScroll: Int) -> Unit = { _, _ -> },
    onReaderInternalScrollChanged: (pageKey: Long, internalScroll: Int) -> Unit = { _, _ -> },
    onReaderInteraction: () -> Unit = {},
    onGridTap: (TapGridArea) -> Unit = {},
    onGridLongTap: (TapGridArea, androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    val content by viewModel.content.collectAsStateWithLifecycle()
    val widePageIds by viewModel.widePageIdsFlow.collectAsStateWithLifecycle()
    val mode by viewModel.readerMode.collectAsStateWithLifecycle()
    // The saved mode is the user's choice; the presentation may not be able to honour its physical
    // layout. Everything that composes or keys the scenes goes through the resolved layout instead.
    val layoutMode = resolveSceneLayoutMode(
        mode = mode,
        isTv = LocalUiPresentationConfig.current.isTv,
    )
    val isWebtoonZoomEnabled by viewModel.isWebtoonZooEnabled.collectAsStateWithLifecycle()
    val isWebtoonMinZoomLocked by viewModel.isWebtoonMinZoomLocked.collectAsStateWithLifecycle()
    val defaultWebtoonZoomOut by viewModel.defaultWebtoonZoomOut.collectAsStateWithLifecycle(initialValue = 0f)
    val isWebtoonGapsEnabled by viewModel.isWebtoonGapsEnabled.collectAsStateWithLifecycle(initialValue = false)
    val isWebtoonPullGestureEnabled by viewModel.isWebtoonPullGestureEnabled.collectAsStateWithLifecycle(initialValue = false)
    val webtoonVolumeKeyScrollDistanceFraction by viewModel.webtoonVolumeKeyScrollDistanceFraction
        .collectAsStateWithLifecycle()
    val readerUiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isChapterBreakEnabled by viewModel.isChapterBreakEnabled.collectAsStateWithLifecycle()
    val chapterTitleResources = LocalContext.current.resources
    // Stable while the option stays on: the handler is a composition local read by every reader.
    val chapterBreakHandler = remember(isChapterBreakEnabled, viewModel, chapterTitleResources) {
        if (isChapterBreakEnabled) {
            ChapterBreakHandler(
                titleAt = { chapterId, offset -> viewModel.chapterTitleAt(chapterId, offset, chapterTitleResources) },
            )
        } else {
            null
        }
    }
    val chapterTitleAt = chapterBreakHandler?.titleAt
    val pageAnimation by viewModel.pageAnimation.collectAsStateWithLifecycle()
    val readerSettings by viewModel.readerSettingsProducer.collectAsStateWithLifecycle()
    val isAnimationEnabled = animationsEnabled && LocalContext.current.isAnimationsEnabled &&
        pageAnimation != ReaderAnimation.NONE
    val context = LocalContext.current
    val doubleTapSlop = remember(context) {
        ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    }
    val bookBackgroundTint = readerSettings.colorFilter?.getBackgroundTint()?.defaultColor
    val resolvedReaderBackgroundColor = resolveComposeReaderBackground(
        background = readerSettings.background,
        context = context,
        themeBackground = MaterialTheme.colorScheme.background.toArgb(),
    )
    val readerBackgroundColor = if (readerSettings.background.isLight(context)) {
        bookBackgroundTint ?: resolvedReaderBackgroundColor
    } else {
        resolvedReaderBackgroundColor
    }
    val readerImageColorFilter = remember(readerSettings.colorFilter) {
        readerSettings.colorFilter.toComposeColorFilter()
    }
    // A different-chapter content state is the atomic target of a manual chapter switch. Within the
    // same chapter, readingState is newer because content.state can still hold the entry-page anchor.
    val restoredState = resolveReaderRestoredState(content.state, viewModel.getCurrentState())
    val initialPosition = resolveReaderInitialPagePosition(content.pages, restoredState)
    val requestedPage = resolvePageKeyPosition(content.pages.map { it.readerKey }, requestedPageKey)
    val services = if (readerSettings.smartZoom && readerSettings.bubbleDictionary) rememberBubbleServices() else null
    val bubble = remember(services, mode, content.state?.chapterId, requestedPageKey, activePageKey, isDoublePage, layoutGeneration) {
        services?.let { BubbleDisplay() }
    }
    if (bubble != null && services != null) BubbleLookupDialog(bubble, services, imagePipeline)
    val bubbleRoot = if (bubble == null) modifier else modifier.onGloballyPositioned { bubble.root = it }
    val readerModifier = bubbleRoot.readerTapGestures(
        onSmartZoomLookup = bubble?.let { it::lift },
        lookupPinned = bubble?.request != null,
        onInteraction = onReaderInteraction,
        smartZoom = readerSettings.smartZoom,
        smartZoomModel = smartZoomModel,
        onTap = onGridTap,
        onLongTap = onGridLongTap,
        doubleTapSlop = doubleTapSlop,
    )

    if (mode == null || content.pages.isEmpty()) {
        return
    }

    val pageChanged: (org.skepsun.kototoro.reader.ui.pager.ReaderPage) -> Unit = { page ->
        val position = content.pages.indexOf(page)
        if (position >= 0 && shouldAcceptReaderPosition(position)) {
            viewModel.onCurrentPageChanged(position, position)
            onReaderPositionChanged(position, 0)
        } else if (position >= 0) {
            Log.d("ReaderDebug", "Ignore pageChanged before ViewModel update position=$position")
        }
    }

    CompositionLocalProvider(LocalBubbleDisplay provides bubble, LocalChapterBreakHandler provides chapterBreakHandler) {
    key(layoutMode, isDoublePage, layoutGeneration) {
    if (isDoublePage) {
        // The two renderer switches are per family: which one owns this layout is decided in
        // resolveSceneReaderEnabled, not by an inline conjunction of the two preferences.
        if (
            resolveSceneReaderEnabled(
                mode = mode ?: ReaderMode.STANDARD,
                isDoublePage = true,
                webtoonSceneReader = readerSettings.isExperimentalSceneReaderEnabled,
                pagedSceneReader = readerSettings.isExperimentalPagedSceneReaderEnabled,
            )
        ) {
            ComposeScenePagedReader(
                pages = content.pages,
                initialPage = initialPosition,
                isDoublePage = true,
                coverPage = readerSettings.isReaderDoubleCoverPage,
                readingDirection = if (mode == ReaderMode.REVERSED) {
                    SceneReadingDirection.RIGHT_TO_LEFT
                } else {
                    SceneReadingDirection.LEFT_TO_RIGHT
                },
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPagesChanged = pagesChanged@ { lowerKey, upperKey, activeKey ->
                    val lower = content.pages.indexOfFirst { it.readerKey == lowerKey }
                    val upper = content.pages.indexOfFirst { it.readerKey == upperKey }
                    if (lower < 0 || upper < lower) {
                        Log.d(
                            "ReaderDebug",
                            "Ignore stale double page callback lowerKey=$lowerKey upperKey=$upperKey contentPages=${content.pages.size}",
                        )
                        return@pagesChanged
                    }
                    val stateBefore = viewModel.getCurrentState()
                    Log.d(
                        "ReaderDebug",
                        "doublePagesChanged lower=$lower upper=$upper activeKey=$activeKey stateBefore=$stateBefore " +
                            "requested=$requestedPage contentPages=${content.pages.size}",
                    )
                    viewModel.onCurrentPageChanged(lower, upper, activeKey)
                    val currentState = viewModel.getCurrentState()
                    val activePos = content.pages.indexOfFirst { it.readerKey == activeKey }
                    val selectedPosition = if (activePos >= 0) {
                        activePos
                    } else {
                        resolveVisiblePageSelection(
                            pages = content.pages,
                            lowerPos = lower,
                            upperPos = upper,
                            currentChapterId = currentState?.chapterId,
                            boundsPageOffset = 1,
                        )
                    }
                    Log.d(
                        "ReaderDebug",
                        "doublePagesChanged selected=$selectedPosition",
                    )
                    onReaderPositionChanged(selectedPosition, 0)
                },
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                onPageRequestInterrupted = onPageRequestInterrupted,
                onRegisterPanTurnHandler = onRegisterPagedPanHandler,
                panBeforePageTurnEnabled = readerSettings.isReaderPanBeforePageTurnEnabled,
                zoomCommand = zoomCommand,
                isZoomEnabled = true,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                pageAnimation = if (isAnimationEnabled) pageAnimation else ReaderAnimation.NONE,
                readerBackground = readerSettings.background,
                readerBackgroundColor = readerBackgroundColor,
                bookBackgroundTint = bookBackgroundTint,
                zoomMode = readerSettings.zoomMode,
                imageColorFilter = readerImageColorFilter,
                scalingConfig = readerSettings.scalingConfig,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                isCropEnabled = readerSettings.isPagesCropEnabledStandard,
                pageOverlay = pageOverlay,
                modifier = readerModifier,
            )
        } else {
            ComposeDoublePageReader(
                widePageIds = widePageIds,
                pages = content.pages,
                initialPage = initialPosition,
                reverseLayout = mode == ReaderMode.REVERSED,
                coverPage = readerSettings.isReaderDoubleCoverPage,
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPagesChanged = pagesChanged@ { lowerPage, upperPage ->
                    val lower = content.pages.indexOfFirst { it.readerKey == lowerPage.readerKey }
                    val upper = content.pages.indexOfFirst { it.readerKey == upperPage.readerKey }
                    if (lower < 0 || upper < lower) {
                        Log.d(
                            "ReaderDebug",
                            "Ignore stale double page callback lowerKey=${lowerPage.readerKey} " +
                                "upperKey=${upperPage.readerKey} contentPages=${content.pages.size}",
                        )
                        return@pagesChanged
                    }
                    val stateBefore = viewModel.getCurrentState()
                    Log.d(
                        "ReaderDebug",
                        "doublePagesChanged lower=$lower upper=$upper stateBefore=$stateBefore " +
                            "requested=$requestedPage contentPages=${content.pages.size} " +
                            "lowerPage=${content.pages.getOrNull(lower)?.chapterId}:${content.pages.getOrNull(lower)?.index} " +
                            "upperPage=${content.pages.getOrNull(upper)?.chapterId}:${content.pages.getOrNull(upper)?.index}",
                    )
                    viewModel.onCurrentPageChanged(lower, upper)
                    // Keep the controller's page key aligned with the same visible-page
                    // policy used by ReaderViewModel. Reporting only the spread's lower
                    // page makes a rotation back to single-page mode restore stale state.
                    val currentState = viewModel.getCurrentState()
                    val selectedPosition = resolveVisiblePageSelection(
                        pages = content.pages,
                        lowerPos = lower,
                        upperPos = upper,
                        currentChapterId = currentState?.chapterId,
                        boundsPageOffset = 1,
                    )
                    Log.d(
                        "ReaderDebug",
                        "doublePagesChanged selected=$selectedPosition " +
                            "selectedPage=${content.pages.getOrNull(selectedPosition)?.chapterId}:${content.pages.getOrNull(selectedPosition)?.index}",
                    )
                    onReaderPositionChanged(selectedPosition, 0)
                },
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                onRegisterPanTurnHandler = onRegisterPagedPanHandler,
                zoomCommand = zoomCommand,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                pageAnimation = if (isAnimationEnabled) pageAnimation else ReaderAnimation.NONE,
                readerBackground = readerSettings.background,
                readerBackgroundColor = readerBackgroundColor,
                bookBackgroundTint = bookBackgroundTint,
                zoomMode = readerSettings.zoomMode,
                imageColorFilter = readerImageColorFilter,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                isCropEnabled = readerSettings.isPagesCropEnabledStandard,
                pageOverlay = pageOverlay,
                modifier = readerModifier,
            )
        }
    } else if (layoutMode == ReaderMode.WEBTOON) {
        if (
            resolveSceneReaderEnabled(
                mode = ReaderMode.WEBTOON,
                isDoublePage = false,
                webtoonSceneReader = readerSettings.isExperimentalSceneReaderEnabled,
                pagedSceneReader = readerSettings.isExperimentalPagedSceneReaderEnabled,
            )
        ) {
            ComposeSceneWebtoonReader(
                pages = content.pages,
                initialPage = initialPosition,
                initialScroll = restoredState?.scroll ?: 0,
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPagesChanged = { lowerPageKey, upperPageKey, activePageKey ->
                    val selectedPosition = content.pages.indexOfFirst { it.readerKey == activePageKey }
                    if (selectedPosition >= 0) {
                        viewModel.onWebtoonPageChanged(lowerPageKey, upperPageKey, activePageKey)
                    }
                    if (selectedPosition >= 0 && shouldAcceptReaderPageKey(activePageKey)) {
                        onReaderPageKeyChanged(activePageKey, 0)
                    } else if (selectedPosition >= 0) {
                        Log.d("ReaderDebug", "Ignore transitional webtoon controller key=$activePageKey")
                    }
                },
                onInternalScrollChanged = { page, scroll ->
                    onReaderInternalScrollChanged(page.readerKey, scroll)
                },
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                webtoonScrollRequest = webtoonScrollRequest,
                webtoonPageTurnRequest = webtoonPageTurnRequest,
                webtoonPageTurnDistanceFraction = webtoonVolumeKeyScrollDistanceFraction,
                zoomCommand = zoomCommand,
                webtoonZoomCommand = webtoonZoomCommand,
                isZoomEnabled = isWebtoonZoomEnabled,
                defaultScale = 1f - defaultWebtoonZoomOut,
                minScale = if (isWebtoonMinZoomLocked) 1f else 0.5f,
                isGapsEnabled = isWebtoonGapsEnabled,
                isPullGestureEnabled = isWebtoonPullGestureEnabled,
                canGoPreviousChapter = readerUiState?.hasPreviousChapter() != false,
                canGoNextChapter = readerUiState?.hasNextChapter() != false,
                onPullChapter = viewModel::switchChapterBy,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                readerBackgroundColor = readerBackgroundColor,
                imageColorFilter = readerImageColorFilter,
                scalingConfig = readerSettings.scalingConfig,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                isCropEnabled = readerSettings.isPagesCropEnabledWebtoon,
                modifier = readerModifier,
            )
        } else {
            ComposeWebtoonReader(
                pages = content.pages,
                initialPage = initialPosition,
                initialScroll = restoredState?.scroll ?: 0,
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPagesChanged = { lowerPageKey, upperPageKey, activePageKey ->
                    val selectedPosition = content.pages.indexOfFirst { it.readerKey == activePageKey }
                    if (selectedPosition >= 0) {
                        // Stable viewport identity is authoritative for reading progress and chapter loading.
                        // Controller transition gating only protects its own navigation anchor.
                        viewModel.onWebtoonPageChanged(lowerPageKey, upperPageKey, activePageKey)
                    }
                    if (selectedPosition >= 0 && shouldAcceptReaderPageKey(activePageKey)) {
                        onReaderPageKeyChanged(activePageKey, 0)
                    } else if (selectedPosition >= 0) {
                        Log.d("ReaderDebug", "Ignore transitional webtoon controller key=$activePageKey")
                    }
                },
                onInternalScrollChanged = { page, scroll ->
                    onReaderInternalScrollChanged(page.readerKey, scroll)
                },
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                webtoonScrollRequest = webtoonScrollRequest,
                webtoonPageTurnRequest = webtoonPageTurnRequest,
                webtoonPageTurnDistanceFraction = webtoonVolumeKeyScrollDistanceFraction,
                zoomCommand = zoomCommand,
                webtoonZoomCommand = webtoonZoomCommand,
                isZoomEnabled = isWebtoonZoomEnabled,
                defaultScale = 1f - defaultWebtoonZoomOut,
                minScale = if (isWebtoonMinZoomLocked) 1f else 0.5f,
                isGapsEnabled = isWebtoonGapsEnabled,
                isPullGestureEnabled = isWebtoonPullGestureEnabled,
                canGoPreviousChapter = readerUiState?.hasPreviousChapter() != false,
                canGoNextChapter = readerUiState?.hasNextChapter() != false,
                onPullChapter = viewModel::switchChapterBy,
                chapterTitleAt = chapterTitleAt,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                readerBackgroundColor = readerBackgroundColor,
                imageColorFilter = readerImageColorFilter,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                isCropEnabled = readerSettings.isPagesCropEnabledWebtoon,
                modifier = readerModifier,
            )
        }
    } else if (layoutMode == ReaderMode.CONTINUOUS_HORIZONTAL) {
        ComposeSceneHorizontalReader(
            pages = content.pages,
            initialPage = initialPosition,
            initialScroll = restoredState?.scroll ?: 0,
            imageLoader = imageLoader,
            imagePipeline = imagePipeline,
            readingDirection = resolveSceneReadingDirection(
                mode = ReaderMode.CONTINUOUS_HORIZONTAL,
                isContinuousHorizontalReversed = readerSettings.isContinuousHorizontalReversed,
            ),
            onPagesChanged = { lowerPageKey, upperPageKey, activePageKey ->
                val selectedPosition = content.pages.indexOfFirst { it.readerKey == activePageKey }
                if (selectedPosition >= 0) {
                    viewModel.onWebtoonPageChanged(lowerPageKey, upperPageKey, activePageKey)
                }
                if (selectedPosition >= 0 && shouldAcceptReaderPageKey(activePageKey)) {
                    onReaderPageKeyChanged(activePageKey, 0)
                } else if (selectedPosition >= 0) {
                    Log.d("ReaderDebug", "Ignore transitional horizontal controller key=$activePageKey")
                }
            },
            onInternalScrollChanged = { page, scroll ->
                onReaderInternalScrollChanged(page.readerKey, scroll)
            },
            requestedPage = requestedPage,
            requestedPageSmooth = requestedPageSmooth,
            horizontalScrollRequest = webtoonScrollRequest,
            zoomCommand = zoomCommand,
            isZoomEnabled = isWebtoonZoomEnabled,
            defaultScale = 1f - defaultWebtoonZoomOut,
            isGapsEnabled = isWebtoonGapsEnabled,
            isPullGestureEnabled = isWebtoonPullGestureEnabled,
            canGoPreviousChapter = readerUiState?.hasPreviousChapter() != false,
            canGoNextChapter = readerUiState?.hasNextChapter() != false,
            onPullChapter = viewModel::switchChapterBy,
            onShowErrorDetails = onShowErrorDetails,
            onRetryError = onRetryError,
            resolveErrorStringId = resolveErrorStringId,
            isAnimationEnabled = isAnimationEnabled,
            readerBackgroundColor = readerBackgroundColor,
            imageColorFilter = readerImageColorFilter,
            scalingConfig = readerSettings.scalingConfig,
            bitmapConfig = readerSettings.bitmapConfig,
            isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
            isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
            isCropEnabled = readerSettings.isPagesCropEnabledWebtoon,
            modifier = readerModifier,
        )
    } else {
        if (
            resolveSceneReaderEnabled(
                mode = mode ?: ReaderMode.STANDARD,
                isDoublePage = false,
                webtoonSceneReader = readerSettings.isExperimentalSceneReaderEnabled,
                pagedSceneReader = readerSettings.isExperimentalPagedSceneReaderEnabled,
            )
        ) {
            ComposeScenePagedReader(
                pages = content.pages,
                initialPage = initialPosition,
                isDoublePage = false,
                coverPage = false,
                readingDirection = resolveSceneReadingDirection(
                    mode = mode ?: ReaderMode.STANDARD,
                    isContinuousHorizontalReversed = readerSettings.isContinuousHorizontalReversed,
                ),
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPagesChanged = { lowerKey, _, activeKey ->
                    val selectedPosition = content.pages.indexOfFirst { it.readerKey == activeKey }
                        .takeIf { it >= 0 } ?: content.pages.indexOfFirst { it.readerKey == lowerKey }
                    if (selectedPosition >= 0 && shouldAcceptReaderPosition(selectedPosition)) {
                        viewModel.onCurrentPageChanged(selectedPosition, selectedPosition)
                        onReaderPositionChanged(selectedPosition, 0)
                    }
                },
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                onPageRequestInterrupted = onPageRequestInterrupted,
                onRegisterPanTurnHandler = onRegisterPagedPanHandler,
                panBeforePageTurnEnabled = readerSettings.isReaderPanBeforePageTurnEnabled,
                zoomCommand = zoomCommand,
                isZoomEnabled = true,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                pageAnimation = if (isAnimationEnabled) pageAnimation else ReaderAnimation.NONE,
                readerBackground = readerSettings.background,
                readerBackgroundColor = readerBackgroundColor,
                bookBackgroundTint = bookBackgroundTint,
                zoomMode = readerSettings.zoomMode,
                imageColorFilter = readerImageColorFilter,
                scalingConfig = readerSettings.scalingConfig,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                isCropEnabled = readerSettings.isPagesCropEnabledStandard,
                pageOverlay = pageOverlay,
                modifier = readerModifier,
            )
        } else {
            ComposePagedReader(
                pages = content.pages,
                initialPage = initialPosition,
                mode = mode ?: ReaderMode.STANDARD,
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                onPageChanged = pageChanged,
                onRegisterPanTurnHandler = onRegisterPagedPanHandler,
                modifier = readerModifier,
                requestedPage = requestedPage,
                requestedPageSmooth = requestedPageSmooth,
                zoomCommand = zoomCommand,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                pageAnimation = if (isAnimationEnabled) pageAnimation else ReaderAnimation.NONE,
                readerBackground = readerSettings.background,
                readerBackgroundColor = readerBackgroundColor,
                bookBackgroundTint = bookBackgroundTint,
                imageColorFilter = readerImageColorFilter,
                bitmapConfig = readerSettings.bitmapConfig,
                isReaderOptimizationEnabled = readerSettings.isReaderOptimizationEnabled,
                isPreloadReductionEnabled = readerSettings.isReaderPreloadReductionEnabled,
                zoomMode = readerSettings.zoomMode,
                isCropEnabled = readerSettings.isPagesCropEnabledStandard,
                pageOverlay = pageOverlay,
            )
        }
    }
    }
    }
}
