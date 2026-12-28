package org.skepsun.kototoro.reader.ui.compose


import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntRect
import coil3.ImageLoader
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlin.math.roundToInt
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.core.prefs.ReaderAnimation
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.reader.ui.loadSeekPreview
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import org.skepsun.kototoro.reader.ui.resolvePagedReaderAnchorPosition
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

internal data class WebtoonImageSize(
    val width: Int,
    val height: Int,
)

internal sealed interface ReaderCropBoundsState {
    data object NotRequired : ReaderCropBoundsState
    data object Loading : ReaderCropBoundsState
    data class Ready(val bounds: IntRect?) : ReaderCropBoundsState
}

@Composable
internal fun rememberReaderCropBounds(
    uri: Uri?,
    isCropEnabled: Boolean,
    imagePipeline: ComposeReaderImagePipeline,
): ReaderCropBoundsState {
    return key(uri, isCropEnabled) {
        val initialState = if (isCropEnabled && uri != null) {
            ReaderCropBoundsState.Loading
        } else {
            ReaderCropBoundsState.NotRequired
        }
        val state by produceState<ReaderCropBoundsState>(initialState, uri, isCropEnabled) {
            if (isCropEnabled && uri != null) {
                value = ReaderCropBoundsState.Ready(imagePipeline.getTrimmedBounds(uri))
            }
        }
        state
    }
}

internal data class DoublePageTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

internal data class ReaderPagerAnimationDebugState(
    val scrolling: Boolean,
    val currentPage: Int,
    val settledPage: Int,
    val targetPage: Int,
    val offsetPercent: Int,
    val anchorPage: Int,
)

internal data class ReaderPagerReportState(
    val isDragged: Boolean,
    val isScrollInProgress: Boolean,
    val settledPage: Int,
    val targetPage: Int,
    val isRestoringAnchor: Boolean,
    val isProgrammaticRequestPending: Boolean,
)

internal data class WebtoonListAnchor(
    val pageKey: Long,
    val offsetPx: Int,
)

internal class WebtoonViewportAnchorState(
    var pageKey: Long,
    var offsetPx: Int,
)

internal data class WebtoonViewportConfiguration(
    val orientation: Int,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
)

internal data class WebtoonViewportUpdate(
    val lowerPageKey: Long?,
    val upperPageKey: Long?,
    val activePageKey: Long?,
    val firstVisibleItemScrollOffset: Int,
    val shouldTrackViewport: Boolean,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ComposePagedReader(
    pages: List<ReaderPage>,
    initialPage: Int,
    mode: ReaderMode,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    onPageChanged: (ReaderPage) -> Unit,
    onRegisterPanTurnHandler: ((Int) -> Boolean) -> (() -> Unit) = { {} },
    requestedPage: Int? = null,
    requestedPageSmooth: Boolean = false,
    zoomCommand: ComposeReaderZoomCommand? = null,
    onShowErrorDetails: (Throwable, String?) -> Unit = { _, _ -> },
    onRetryError: (Throwable, retry: () -> Unit) -> Unit = { _, retry -> retry() },
    resolveErrorStringId: (Throwable) -> Int = { 0 },
    isAnimationEnabled: Boolean = true,
    pageAnimation: ReaderAnimation = ReaderAnimation.DEFAULT,
    readerBackground: ReaderBackground = ReaderBackground.BLACK,
    readerBackgroundColor: Int = android.graphics.Color.BLACK,
    bookBackgroundTint: Int? = null,
    imageColorFilter: ColorFilter? = null,
    bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    isReaderOptimizationEnabled: Boolean = false,
    isPreloadReductionEnabled: Boolean = false,
    zoomMode: ZoomMode = ZoomMode.FIT_CENTER,
    isCropEnabled: Boolean = false,
    pageOverlay: @Composable BoxScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (pages.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            KototoroLoadingIndicator()
        }
        return
    }

    var displayedPages by remember { mutableStateOf(pages) }
    val reverseLayout = mode == ReaderMode.REVERSED
    val isVertical = mode == ReaderMode.VERTICAL
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(displayedPages.indices),
        pageCount = { displayedPages.size },
    )
    val isPagerDragged by pagerState.interactionSource.collectIsDraggedAsState()
    var isRestoringPageAnchor by remember { mutableStateOf(false) }
    var advancedAnchorPage by remember(pagerState) { mutableIntStateOf(pagerState.currentPage) }
    LaunchedEffect(pagerState, pageAnimation) {
        snapshotFlow {
            Triple(
                pagerState.isScrollInProgress,
                pagerState.currentPage,
                pagerState.currentPageOffsetFraction,
            )
        }.collect { (isScrolling, currentPage, offsetFraction) ->
            if (pageAnimation == ReaderAnimation.ADVANCED) {
                advancedAnchorPage = resolveAdvancedAnimationAnchor(
                    anchorPage = advancedAnchorPage,
                    currentPage = currentPage,
                    currentPageOffsetFraction = offsetFraction,
                    isScrollInProgress = isScrolling,
                )
            }
        }
    }
    LaunchedEffect(pagerState, pageAnimation, advancedAnchorPage) {
        if (pageAnimation != ReaderAnimation.ADVANCED) return@LaunchedEffect
        snapshotFlow {
            ReaderPagerAnimationDebugState(
                scrolling = pagerState.isScrollInProgress,
                currentPage = pagerState.currentPage,
                settledPage = pagerState.settledPage,
                targetPage = pagerState.targetPage,
                offsetPercent = (pagerState.currentPageOffsetFraction * 100f).roundToInt(),
                anchorPage = advancedAnchorPage,
            )
        }.distinctUntilChanged().collect { state ->
            Log.d(READER_ANIMATION_DEBUG_TAG, "advanced single $state")
        }
    }
    var hasAppliedInitialPosition by remember { mutableStateOf(false) }
    LaunchedEffect(displayedPages) {
        if (!hasAppliedInitialPosition) {
            val target = initialPage.coerceIn(displayedPages.indices)
            if (pagerState.currentPage != target) pagerState.scrollToPage(target)
            hasAppliedInitialPosition = true
        }
    }
    LaunchedEffect(pages, pagerState.isScrollInProgress) {
        if (!pagerState.isScrollInProgress && displayedPages !== pages) {
            val anchorPageKey = displayedPages.getOrNull(pagerState.settledPage)?.readerKey
            val anchorPosition = resolvePagedReaderAnchorPosition(
                pageKeys = pages.map(ReaderPage::readerKey),
                anchorPageKey = anchorPageKey,
                fallbackPosition = pagerState.settledPage,
            ) ?: return@LaunchedEffect
            isRestoringPageAnchor = true
            try {
                displayedPages = pages
                withFrameNanos { }
                if (pagerState.currentPage != anchorPosition) {
                    pagerState.scrollToPage(anchorPosition)
                }
            } finally {
                isRestoringPageAnchor = false
            }
        }
    }
    LaunchedEffect(pagerState, displayedPages, isRestoringPageAnchor, requestedPage) {
        snapshotFlow {
            ReaderPagerReportState(
                isDragged = isPagerDragged,
                isScrollInProgress = pagerState.isScrollInProgress,
                settledPage = pagerState.settledPage,
                targetPage = pagerState.targetPage,
                isRestoringAnchor = isRestoringPageAnchor,
                isProgrammaticRequestPending = requestedPage != null,
            )
        }
            .mapNotNull { state ->
                resolveReaderPageToReport(
                    isDragged = state.isDragged,
                    isScrollInProgress = state.isScrollInProgress,
                    settledPage = state.settledPage,
                    targetPage = state.targetPage,
                    isRestoringAnchor = state.isRestoringAnchor,
                    isProgrammaticRequestPending = state.isProgrammaticRequestPending,
                )
            }
            .distinctUntilChanged()
            .collect { position ->
                displayedPages.getOrNull(position)?.let(onPageChanged)
            }
    }

    val context = LocalContext.current
    var seekPreview by remember(displayedPages) { mutableStateOf<Pair<Long, ImageBitmap>?>(null) }
    LaunchedEffect(requestedPage, requestedPageSmooth, isAnimationEnabled, displayedPages) {
        requestedPage?.takeIf { it in displayedPages.indices && it != pagerState.currentPage }?.let {
            if (shouldAnimatePageNavigation(pagerState.currentPage, it, requestedPageSmooth, isAnimationEnabled)) {
                pagerState.animateScrollToPage(it)
            } else {
                val page = displayedPages[it]
                val offscreen = kotlin.math.abs(pagerState.currentPage - it) >
                    resolveReaderBeyondViewportPageCount(isPreloadReductionEnabled)
                if (!requestedPageSmooth && offscreen && !page.isChapterBreak && page.split == ReaderPageSplit.NONE) {
                    // Keep the last frame visible while obtaining a small local image. The full renderer
                    // must still get a chance to load if storage is slow or the thumbnail is unavailable.
                    seekPreview = withTimeoutOrNull(120L) {
                        loadSeekPreview(context, page, imagePipeline, imageLoader, allowNetwork = false)
                    }?.let { bitmap -> page.readerKey to bitmap }
                }
                pagerState.scrollToPage(it)
            }
        }
    }
    val pageCurlState = rememberComposeReaderPageCurlState()
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (!pagerState.isScrollInProgress) pageCurlState.resetDrag()
    }
    val isSimulationCurlUnfolding = resolvePageCurlUnfolding(
        settledPage = pagerState.settledPage,
        targetPage = pagerState.targetPage,
        horizontalDragFraction = pageCurlState.horizontalDragFraction,
        isReadingReversed = reverseLayout && !isVertical,
        verticalDragFraction = pageCurlState.verticalDragFraction,
        isVertical = isVertical,
    )

    val pageContent: @Composable PagerScope.(Int) -> Unit = { position ->
        val page = displayedPages[position]
        val transform = if (pageAnimation == ReaderAnimation.DEFAULT || pageAnimation == ReaderAnimation.ADVANCED) {
            ComposeReaderPageTransform()
        } else {
            val logicalOffset = (position - pagerState.currentPage) - pagerState.currentPageOffsetFraction
            resolveComposeReaderPageTransform(
                animation = pageAnimation,
                pageOffset = if (reverseLayout && !isVertical) -logicalOffset else logicalOffset,
                isVertical = isVertical,
                isReversed = reverseLayout,
                isCurlUnfolding = isSimulationCurlUnfolding,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(if (pageAnimation == ReaderAnimation.ADVANCED) advancedPagerZIndex(position) else transform.zIndex)
                .graphicsLayer {
                    val translation = if (pageAnimation == ReaderAnimation.ADVANCED) {
                        advancedPagerPinOffset(
                            page = position,
                            anchorPage = advancedAnchorPage,
                            currentPage = pagerState.currentPage,
                            currentPageOffsetFraction = pagerState.currentPageOffsetFraction,
                            isScrollInProgress = pagerState.isScrollInProgress,
                            isReversed = reverseLayout && !isVertical,
                        )
                    } else {
                        transform.translationFactor
                    }
                    alpha = transform.alpha
                    translationX = if (isVertical) 0f else translation * size.width
                    translationY = if (isVertical) translation * size.height else 0f
                }
                .composeReaderPageCurl(transform, isVertical, reverseLayout, pageCurlState),
        ) {
            ComposeReaderPage(
                page = page,
                imageLoader = imageLoader,
                imagePipeline = imagePipeline,
                zoomCommand = zoomCommand,
                onShowErrorDetails = onShowErrorDetails,
                onRetryError = onRetryError,
                resolveErrorStringId = resolveErrorStringId,
                isAnimationEnabled = isAnimationEnabled,
                readerBackground = readerBackground,
                readerBackgroundColor = readerBackgroundColor,
                bookBackgroundTint = bookBackgroundTint,
                imageColorFilter = imageColorFilter,
                bitmapConfig = bitmapConfig,
                isReaderOptimizationEnabled = isReaderOptimizationEnabled,
                zoomMode = zoomMode,
                isCropEnabled = isCropEnabled,
                isPageVisible = pagerState.settledPage == position,
                seekPreview = seekPreview?.takeIf { it.first == page.readerKey }?.second,
                modifier = Modifier.fillMaxSize(),
            )
            when (pageAnimation) {
                ReaderAnimation.SIMULATION -> ComposeReaderSimulationPageShadow(transform)
                else -> Unit
            }
        }
    }

    val panTurnReadingDirection = when (mode) {
        ReaderMode.REVERSED -> org.skepsun.kototoro.reader.core.SceneReadingDirection.RIGHT_TO_LEFT
        ReaderMode.VERTICAL -> org.skepsun.kototoro.reader.core.SceneReadingDirection.TOP_TO_BOTTOM
        else -> org.skepsun.kototoro.reader.core.SceneReadingDirection.LEFT_TO_RIGHT
    }
    val currentOnRegisterPanTurnHandler = androidx.compose.runtime.rememberUpdatedState(onRegisterPanTurnHandler)
    val panTurnHost = remember(panTurnReadingDirection) {
        PagedPanTurnHost(
            readingDirection = panTurnReadingDirection,
            register = { handler -> currentOnRegisterPanTurnHandler.value(handler) },
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalPagedPanTurnHost provides panTurnHost) {
        Box(modifier = modifier.fillMaxSize()) {
            if (isVertical) {
                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = resolveReaderBeyondViewportPageCount(isPreloadReductionEnabled),
                    modifier = Modifier
                        .fillMaxSize()
                        .trackComposeReaderPageCurl(pageCurlState, pageAnimation == ReaderAnimation.SIMULATION),
                    key = { displayedPages[it].readerKey },
                    pageContent = pageContent,
                )
            } else {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = resolveReaderBeyondViewportPageCount(isPreloadReductionEnabled),
                    modifier = Modifier
                        .fillMaxSize()
                        .trackComposeReaderPageCurl(pageCurlState, pageAnimation == ReaderAnimation.SIMULATION),
                    reverseLayout = reverseLayout,
                    key = { displayedPages[it].readerKey },
                    pageContent = pageContent,
                )
            }
            pageOverlay()
        }
    }
}

internal fun resolveReaderBeyondViewportPageCount(isPreloadReductionEnabled: Boolean): Int =
    if (isPreloadReductionEnabled) 0 else 1

internal fun resolveWebtoonAheadCacheFraction(isPreloadReductionEnabled: Boolean): Float =
    if (isPreloadReductionEnabled) 0f else WEBTOON_AHEAD_CACHE_FRACTION

internal fun resolveWebtoonGestureBoundaryHandoff(
    scale: Float,
    desiredY: Float,
    boundedY: Float,
    isTransformGesture: Boolean,
): Int = if (isTransformGesture) 0 else resolveWebtoonBoundaryHandoff(scale, desiredY, boundedY)

internal fun resolveReaderPageToReport(
    isDragged: Boolean,
    isScrollInProgress: Boolean,
    settledPage: Int,
    targetPage: Int,
    isRestoringAnchor: Boolean,
    isProgrammaticRequestPending: Boolean = false,
): Int? = when {
    isRestoringAnchor || isDragged -> null
    isScrollInProgress && isProgrammaticRequestPending -> null
    isScrollInProgress -> targetPage
    else -> settledPage
}

internal fun shouldFlingAfterTransform(singlePointerTransformed: Boolean, hadMultiplePointers: Boolean): Boolean =
    singlePointerTransformed && !hadMultiplePointers

internal const val ZOOM_ANIMATION_DURATION_MS = 220
internal const val PAGED_ZOOM_EPSILON = 0.001f
internal const val SIMULATION_PAGE_EPSILON = 0.001f
internal const val READER_ANIMATION_DEBUG_TAG = "ReaderPageAnimation"
private const val WEBTOON_AHEAD_CACHE_FRACTION = 2f
internal const val WEBTOON_PAGE_CONTENT_TYPE = "webtoon_page"
internal const val WEBTOON_PULL_THRESHOLD = 0.3f
internal const val READER_WINDOW_LOG_TAG = "ReaderWindow"
internal const val AUTO_BACKGROUND_SAMPLE_SIZE = 64
