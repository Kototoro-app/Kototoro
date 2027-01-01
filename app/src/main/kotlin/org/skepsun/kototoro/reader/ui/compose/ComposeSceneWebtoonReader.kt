package org.skepsun.kototoro.reader.ui.compose

import android.graphics.Bitmap
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageGeometryHint
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ReaderCameraSnapshot
import org.skepsun.kototoro.reader.core.ReaderChapterRatioEstimator
import org.skepsun.kototoro.reader.core.ReaderPrediction
import org.skepsun.kototoro.reader.core.ReaderPredictionConfig
import org.skepsun.kototoro.reader.core.ReaderViewport
import org.skepsun.kototoro.reader.core.SceneResourceWindowRequest
import org.skepsun.kototoro.reader.core.VerticalReaderScene
import org.skepsun.kototoro.reader.core.ViewportMotion
import org.skepsun.kototoro.reader.image.RendererCapabilities
import org.skepsun.kototoro.reader.image.KototoroImagePipelineAdapter
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import org.skepsun.kototoro.reader.image.ReaderImageLoadState
import org.skepsun.kototoro.reader.image.ReaderImagePipeline
import org.skepsun.kototoro.reader.render.arr.AdaptiveRefreshRateHelper
import org.skepsun.kototoro.reader.render.compose.ComposeSceneRenderer
import org.skepsun.kototoro.reader.render.compose.resolvePlaceholderIndicatorCenters
import org.skepsun.kototoro.reader.render.compose.SceneImagePresentationCoordinator
import org.skepsun.kototoro.reader.render.compose.rememberComposeSceneScrollState
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import kotlin.math.roundToInt

/**
 * End-to-end Webtoon reader composable driven by the decoupled Reader Scene Engine (ADR 0002).
 *
 * Integrates:
 * - [VerticalReaderScene] for pure geometric layout, anchored correction, and active page detection.
 * - [ReaderPrediction] for lookahead prefetching based on [ViewportMotion].
 * - [KototoroImagePipelineAdapter] for resource fetching and deduplicated image decoding.
 * - [ComposeSceneRenderer] for Draw-phase rendering bypassing Composition/Layout.
 */
@Composable
fun ComposeSceneWebtoonReader(
    pages: List<ReaderPage>,
    initialPage: Int,
    initialScroll: Int,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    onPagesChanged: (lowerKey: Long, upperKey: Long, activeKey: Long) -> Unit,
    onInternalScrollChanged: (page: ReaderPage, scroll: Int) -> Unit,
    requestedPage: Int? = null,
    requestedPageSmooth: Boolean = false,
    webtoonScrollRequest: ComposeReaderScrollRequest? = null,
    webtoonPageTurnRequest: ComposeWebtoonPageTurnRequest? = null,
    webtoonPageTurnDistanceFraction: Float = 0.9f,
    zoomCommand: ComposeReaderZoomCommand? = null,
    webtoonZoomCommand: ComposeWebtoonZoomCommand? = null,
    isZoomEnabled: Boolean = false,
    defaultScale: Float = 1f,
    /** Lowest canvas scale; 1f stops the strip from shrinking below the screen width. */
    minScale: Float = 0.5f,
    isGapsEnabled: Boolean = false,
    isPullGestureEnabled: Boolean = false,
    canGoPreviousChapter: Boolean = true,
    canGoNextChapter: Boolean = true,
    onPullChapter: (delta: Int) -> Unit = {},
    onShowErrorDetails: (Throwable, String?) -> Unit = { _, _ -> },
    onRetryError: (Throwable, retry: () -> Unit) -> Unit = { _, retry -> retry() },
    resolveErrorStringId: (Throwable) -> Int = ExceptionResolver::getResolveStringId,
    isAnimationEnabled: Boolean = true,
    isReaderOptimizationEnabled: Boolean = false,
    isPreloadReductionEnabled: Boolean = false,
    isCropEnabled: Boolean = false,
    bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    imageColorFilter: ColorFilter? = null,
    scalingConfig: org.skepsun.kototoro.reader.image.ReaderScalingConfig =
        org.skepsun.kototoro.reader.image.ReaderScalingConfig.Default,
    modifier: Modifier = Modifier,
    readerBackgroundColor: Int = android.graphics.Color.BLACK,
) {
    if (pages.isEmpty()) return

    // Chapter break strips go between chapters here; positions from the caller refer to the list without them.
    val chapterBreakHandler = LocalChapterBreakHandler.current
    val breakDensity = LocalDensity.current.density
    val sourcePages = pages
    val pages = remember(sourcePages, chapterBreakHandler != null) {
        withSceneChapterBreaks(sourcePages, chapterBreakHandler != null)
    }
    val initialPage = sceneShownPosition(initialPage, sourcePages, pages)
    val requestedPage = requestedPage?.let { sceneShownPosition(it, sourcePages, pages) }
    val reportPages = { lower: Long, upper: Long, active: Long ->
        onPagesChanged(
            sceneReportedKey(lower, pages),
            sceneReportedKey(upper, pages),
            sceneReportedKey(active, pages),
        )
    }

    val context = LocalContext.current
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()

    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }

    val pageMap = remember(pages) {
        pages.associateBy { it.stableKey }
    }
    val currentPageMap = rememberUpdatedState(pageMap)
    val pageLookup: (PageId) -> ReaderPage? = remember {
        { id -> currentPageMap.value.get(id.value)?.takeUnless { it.isChapterBreak } }
    }
    // The scene keys pages by their stable identity; everything outside of it uses the key of the current load.
    val readerKeyOf: (PageId) -> Long = remember {
        { id -> currentPageMap.value[id.value]?.readerKey ?: id.value }
    }

    val density = LocalDensity.current
    val pageGapPx = if (isGapsEnabled) {
        with(density) { dimensionResource(R.dimen.webtoon_pages_gap).roundToPx() }
    } else {
        0
    }

    val lodTolerance = org.skepsun.kototoro.reader.ui.scaling.resolveLodResolutionTolerance(scalingConfig.downsampling)
    val deviceTotalRamBytes = rememberDeviceTotalRamBytes(context)
    val decodeBudget = remember(scalingConfig.downsampling, deviceTotalRamBytes) {
        org.skepsun.kototoro.reader.ui.scaling.resolveReaderDecodeBudget(
            downsamplingMode = scalingConfig.downsampling,
            deviceTotalRamBytes = deviceTotalRamBytes,
        )
    }
    val adapter = remember(
        imagePipeline,
        imageLoader,
        isCropEnabled,
        bitmapConfig,
        isReaderOptimizationEnabled,
        lodTolerance,
        decodeBudget,
    ) {
        KototoroImagePipelineAdapter(
            context = context,
            composePipeline = imagePipeline,
            imageLoader = imageLoader,
            scope = coroutineScope,
            pageLookup = pageLookup,
            isCropEnabled = isCropEnabled,
            bitmapConfig = bitmapConfig,
            isReaderOptimizationEnabled = isReaderOptimizationEnabled,
            decodePlanner = org.skepsun.kototoro.reader.image.DecodePlanner(
                tilePolicy = org.skepsun.kototoro.reader.image.TilePolicy(
                    defaultWorkingSetCostBudgetBytes = decodeBudget.workingSetBudgetBytes,
                ),
                lodPolicy = org.skepsun.kototoro.reader.image.ReaderLodPolicy(
                    resolutionToleranceFraction = lodTolerance,
                ),
                maxFullDecodePixels = decodeBudget.maxFullDecodePixels,
            ),
            viewportSizeProvider = {
                IntSize(
                    viewportWidthPx.toInt().coerceAtLeast(100),
                    viewportHeightPx.toInt().coerceAtLeast(100),
                )
            },
        )
    }

    DisposableEffect(adapter) {
        onDispose { adapter.close() }
    }

    val resourceWindowPlanner = remember(isPreloadReductionEnabled, adapter) {
        val config = if (isPreloadReductionEnabled) {
            ReaderPredictionConfig(
                staticAheadFraction = 1.0f,
                staticBehindFraction = 0.5f,
                lookaheadHorizonSeconds = 0.4f,
                maxLookaheadExtraPx = 3000f,
            )
        } else {
            ReaderPredictionConfig(
                staticAheadFraction = 3.0f,
                staticBehindFraction = 1.5f,
                lookaheadHorizonSeconds = 0.8f,
                maxLookaheadExtraPx = 8000f,
            )
        }
        ReaderPrediction(config)
    }

    // Scene is created once width is measured, supporting gaps between pages
    val scene = remember(viewportWidthPx, pageGapPx) {
        if (viewportWidthPx <= 0f) null
        else {
            VerticalReaderScene(
                availableWidth = viewportWidthPx.toInt(),
                defaultViewportHeight = viewportHeightPx.toInt().coerceAtLeast(1000),
                initialPages = createInitialScenePageHints(
                    pages,
                    adapter,
                    breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = false),
                ),
                pageSpacingPx = pageGapPx,
            )
        }
    }

    val initialPosition = remember(pages, initialPage) {
        initialPage.coerceIn(pages.indices)
    }
    val initialTargetScrollY = remember(scene, initialPosition, initialScroll) {
        if (scene != null && initialPosition in pages.indices) {
            val targetPage = pages[initialPosition]
            val pageTop = scene.resolvePageScrollPosition(PageId(targetPage.stableKey)) ?: 0f
            pageTop + initialScroll.toFloat()
        } else {
            0f
        }
    }
    val initialMaxScroll = remember(scene, viewportHeightPx) {
        if (scene != null && viewportHeightPx > 0f) {
            (scene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
        } else {
            Float.MAX_VALUE
        }
    }
    val scrollState = rememberComposeSceneScrollState(
        initialScrollY = initialTargetScrollY,
        maxScrollY = initialMaxScroll,
        key = scene,
    )
    var hasAppliedInitialPosition by remember { mutableStateOf(false) }
    var rendererCapabilitiesReported by remember(adapter) { mutableStateOf(false) }
    val retainedAssets by adapter.assets.collectAsStateWithLifecycle()
    var currentMotion by remember { mutableStateOf(ViewportMotion.Idle) }
    var lastReportedPages by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    var statusPageId by remember { mutableStateOf(PageId(pages[initialPosition].stableKey)) }

    var pullState by remember { mutableStateOf(WebtoonPullState()) }
    var canvasScale by remember(defaultScale) { mutableFloatStateOf(defaultScale.coerceIn(minScale, 1f)) }
    var canvasOffsetX by remember { mutableFloatStateOf(0f) }
    var canvasOffsetY by remember { mutableFloatStateOf(0f) }
    val zoomAnimationScope = rememberCoroutineScope()
    var isZoomGestureActive by remember { mutableStateOf(false) }
    var isZoomAnimating by remember { mutableStateOf(false) }
    var isCanvasFlinging by remember { mutableStateOf(false) }
    val webtoonNavigationScope = rememberCoroutineScope()
    val reverseDoubleTapDrag = LocalReverseReaderDoubleTapDrag.current
    val doubleTapSlop = remember(context) {
        ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    }
    val webtoonDecay = FloatExponentialDecaySpec()
    var webtoonZoomAnimationJob by remember { mutableStateOf<Job?>(null) }
    var webtoonFlingJob by remember { mutableStateOf<Job?>(null) }
    var webtoonNavigationJob by remember { mutableStateOf<Job?>(null) }
    var wasZoomEnabled by remember { mutableStateOf(isZoomEnabled) }

    // Chapter-wide ratio of the decoded pages: sizes the still-loading placeholders so they
    // match the real image size once the chapter's ratio has converged. Keyed by chapter so
    // boundary-loading window expansions keep the converged estimate.
    val ratioEstimator = remember(pages.firstOrNull()?.chapterId) { ReaderChapterRatioEstimator() }
    // The asset callback outlives window expansions: it must relay out the current window with the
    // current estimator, or a relayout rebuilds the scene from the launch chapter alone.
    val currentResourceWindowPlanner = rememberUpdatedState(resourceWindowPlanner)
    val currentAdapter = rememberUpdatedState(adapter)
    val currentPages = rememberUpdatedState(pages)
    val currentRatioEstimator = rememberUpdatedState(ratioEstimator)

    val activeScene = scene

    // Unified resource window update used by both initial prime, scroll events, and asset resolution
    fun updateResourceWindow(
        currentScene: VerticalReaderScene,
        currentY: Float,
        motion: ViewportMotion,
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
        val vp = ReaderViewport(FloatRect.fromLtwh(0f, currentY, viewportWidthPx, viewportHeightPx))
        val frame = currentScene.resolve(vp)

        // 1. Consume progress from the same frame instead of resolving the scene repeatedly.
        val progress = frame.progress
        progress.activePageId?.let { statusPageId = it }
        val lowerId = progress.lowerPageId
        val upperId = progress.upperPageId
        val activeId = progress.activePageId
        if (lowerId != null && upperId != null && activeId != null && hasAppliedInitialPosition) {
            val lowerKey = readerKeyOf(lowerId)
            val upperKey = readerKeyOf(upperId)
            // The progress anchor stays on the first visible page (its intra-page offset is relative to
            // that page); the page reported as current is the one under the viewport's center line.
            val activeKey = resolveCenterWebtoonPageKey(
                items = frame.visibleNodes.map { node ->
                    WebtoonVisibleItem(
                        pageKey = readerKeyOf(node.pageId),
                        offsetPx = (node.sceneBounds.top - currentY).roundToInt(),
                        sizePx = node.sceneBounds.height.roundToInt(),
                    )
                },
                viewportStartPx = 0,
                viewportEndPx = viewportHeightPx.roundToInt(),
            ) ?: readerKeyOf(activeId)

            val newReported = Triple(lowerKey, upperKey, activeKey)
            if (lastReportedPages != newReported) {
                lastReportedPages = newReported
                reportPages(lowerKey, upperKey, activeKey)
            }

            val activePage = if (pageMap[activeId.value]?.isChapterBreak == true) {
                null
            } else {
                pageLookup(activeId) ?: pages.firstOrNull()
            }
            if (activePage != null) {
                val pageRelativeScroll = progress.intraPageOffsetPx.roundToInt()
                onInternalScrollChanged(activePage, pageRelativeScroll)
            }
        }

        // 2. Pixel-level scroll updates do not resubmit an unchanged resource window.
        val activeAdapter = currentAdapter.value
        currentResourceWindowPlanner.value.plan(
            SceneResourceWindowRequest(scene = currentScene, frame = frame, motion = motion),
        )?.let {
            activeAdapter.updateResourceWindow(it)
        }

        // 3. For visible Tiled pages, request intersecting lattice tiles
        SceneImagePresentationCoordinator.coordinateVisibleTiles(frame, activeAdapter)
    }

    // Preserve visual reading anchor and exact geometry hints across cross-chapter window expansions.
    // Keyed on the launch position too: an expansion that lands after the scene is built but before
    // the first full viewport is otherwise skipped for good, clamping the reader to the launch chapter.
    LaunchedEffect(pages, scene, hasAppliedInitialPosition) {
        if (scene != null && hasAppliedInitialPosition) {
            val currentVp = ReaderViewport(
                FloatRect.fromLtwh(0f, scrollState.scrollY, viewportWidthPx, viewportHeightPx),
            )
            val newHints = createInitialScenePageHints(
                pages,
                adapter,
                unknownPageRatio = ratioEstimator.convergedRatio,
                breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = false),
            )
            val compensation = scene.updatePages(newHints, currentVp)
            if (viewportHeightPx > 0f) {
                scrollState.maxScrollY = (scene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
            }
            if (compensation != null) {
                if (compensation.deltaY != 0f) {
                    scrollState.snapBy(compensation.deltaY)
                }
            } else if (initialPosition in pages.indices) {
                val targetPage = pages[initialPosition]
                val newTop = scene.resolvePageScrollPosition(PageId(targetPage.stableKey)) ?: 0f
                val targetScroll = (newTop + initialScroll.toFloat()).coerceIn(0f, scrollState.maxScrollY)
                scrollState.snapTo(targetScroll)
            }
            updateResourceWindow(scene, scrollState.scrollY, currentMotion)
            adapter.reloadChangedPages()
        }
    }

    /**
     * Applies a chapter-average aspect ratio to the still-unknown pages: their placeholder
     * geometry then matches the real image size, and [VerticalReaderScene.updatePages] keeps
     * the exact geometries and the active page's visual anchor stable.
     */
    fun applyRatioRelayout(ratio: Float) {
        val currentScene = activeScene ?: return
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f || !hasAppliedInitialPosition) return
        val currentVp = ReaderViewport(
            FloatRect.fromLtwh(0f, scrollState.scrollY, viewportWidthPx, viewportHeightPx),
        )
        val newHints = createInitialScenePageHints(
            currentPages.value,
            adapter,
            unknownPageRatio = ratio,
            breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = false),
        )
        val compensation = currentScene.updatePages(newHints, currentVp)
        scrollState.maxScrollY = (currentScene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
        if (compensation != null && compensation.deltaY != 0f) {
            scrollState.snapBy(compensation.deltaY)
        }
        updateResourceWindow(currentScene, scrollState.scrollY, currentMotion)
    }

    fun dispatchWebtoonScroll(deltaPx: Float) {
        if (deltaPx.isFinite() && deltaPx != 0f && activeScene != null && viewportHeightPx > 0f) {
            val maxScroll = (activeScene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
            scrollState.maxScrollY = maxScroll
            val newScroll = (scrollState.scrollY + deltaPx).coerceIn(0f, maxScroll)
            scrollState.snapTo(newScroll)
            updateResourceWindow(activeScene, newScroll, currentMotion)
        }
    }

    fun clampCanvasOffset(scale: Float, x: Float, y: Float): Offset {
        val bounds = resolveWebtoonCanvasOffsetBounds(viewportWidthPx.toInt(), viewportHeightPx.toInt(), scale)
        return Offset(
            x.coerceIn(bounds.minX, bounds.maxX),
            y.coerceIn(bounds.minY, bounds.maxY),
        )
    }

    fun applyCanvasPan(pan: Offset, isTransformGesture: Boolean) {
        if (!pan.x.isFinite() || !pan.y.isFinite()) return
        val desiredX = canvasOffsetX + pan.x
        val desiredY = canvasOffsetY + pan.y
        val bounded = clampCanvasOffset(canvasScale, desiredX, desiredY)
        canvasOffsetX = bounded.x
        canvasOffsetY = bounded.y
        dispatchWebtoonScroll(
            resolveWebtoonGestureBoundaryHandoff(
                scale = canvasScale,
                desiredY = desiredY,
                boundedY = bounded.y,
                isTransformGesture = isTransformGesture,
            ).toFloat(),
        )
    }

    fun contentCoordinateAtFocus(
        scale: Float,
        offset: Float,
        focus: Float,
        layoutSize: Int,
    ): Float {
        val safeScale = scale.coerceAtLeast(0.01f)
        val center = layoutSize / 2f
        return center + (focus - offset - center) / safeScale
    }

    fun applyCanvasScaleAtFocus(
        nextScale: Float,
        focus: Offset,
        isTransformGesture: Boolean = false,
    ) {
        if (!nextScale.isFinite() || !focus.x.isFinite() || !focus.y.isFinite()) return
        val previousScale = canvasScale
        val previousLayoutHeight = resolveWebtoonLayoutViewportHeight(viewportHeightPx.toInt(), previousScale)
        val nextLayoutHeight = resolveWebtoonLayoutViewportHeight(viewportHeightPx.toInt(), nextScale)
        val focusedContentY = contentCoordinateAtFocus(
            scale = previousScale,
            offset = canvasOffsetY,
            focus = focus.y,
            layoutSize = previousLayoutHeight,
        )
        val nextCenter = Offset(viewportWidthPx / 2f, nextLayoutHeight / 2f)
        val focusedContentX = contentCoordinateAtFocus(
            scale = previousScale,
            offset = canvasOffsetX,
            focus = focus.x,
            layoutSize = viewportWidthPx.toInt(),
        )
        val desiredOffset = Offset(
            x = focus.x - (nextCenter.x + nextScale * (focusedContentX - nextCenter.x)),
            y = focus.y - (nextCenter.y + nextScale * (focusedContentY - nextCenter.y)),
        )
        canvasScale = nextScale
        val bounded = clampCanvasOffset(
            nextScale,
            desiredOffset.x,
            desiredOffset.y,
        )
        canvasOffsetX = bounded.x
        canvasOffsetY = bounded.y

        val newFocusedContentY = contentCoordinateAtFocus(
            scale = nextScale,
            offset = bounded.y,
            focus = focus.y,
            layoutSize = nextLayoutHeight,
        )
        if (!isTransformGesture) dispatchWebtoonScroll(focusedContentY - newFocusedContentY)
    }

    suspend fun flingCanvas(velocity: Velocity) {
        if (canvasScale <= 1f || maxOf(kotlin.math.abs(velocity.x), kotlin.math.abs(velocity.y)) < 50f) return
        isZoomAnimating = true
        try {
            coroutineScope {
                launch {
                    animateDecay(canvasOffsetX, velocity.x, webtoonDecay) { value, _ ->
                        canvasOffsetX = clampCanvasOffset(canvasScale, value, canvasOffsetY).x
                    }
                }
                launch {
                    var previousValue = canvasOffsetY
                    animateDecay(canvasOffsetY, velocity.y, webtoonDecay) { value, _ ->
                        val desiredY = canvasOffsetY + (value - previousValue)
                        val bounded = clampCanvasOffset(canvasScale, canvasOffsetX, desiredY)
                        canvasOffsetY = bounded.y
                        dispatchWebtoonScroll(resolveWebtoonBoundaryHandoff(canvasScale, desiredY, bounded.y).toFloat())
                        previousValue = value
                    }
                }
            }
        } finally {
            isZoomAnimating = false
        }
    }

    suspend fun animateWebtoonScaleTo(
        targetScale: Float,
        focus: Offset = Offset(viewportWidthPx / 2f, viewportHeightPx / 2f),
    ) {
        if (!isAnimationEnabled) {
            applyCanvasScaleAtFocus(targetScale, focus)
            return
        }
        isZoomAnimating = true
        try {
            animate(
                initialValue = canvasScale,
                targetValue = targetScale,
                animationSpec = tween(ZOOM_ANIMATION_DURATION_MS),
            ) { value, _ ->
                applyCanvasScaleAtFocus(value, focus)
            }
        } finally {
            isZoomAnimating = false
        }
    }

    LaunchedEffect(defaultScale, viewportHeightPx, viewportWidthPx) {
        val bounded = clampCanvasOffset(canvasScale, canvasOffsetX, canvasOffsetY)
        canvasOffsetX = bounded.x
        canvasOffsetY = bounded.y
    }

    LaunchedEffect(isZoomEnabled) {
        if (wasZoomEnabled && !isZoomEnabled) {
            webtoonZoomAnimationJob?.cancel()
            webtoonFlingJob?.cancel()
            canvasScale = 1f
            canvasOffsetX = 0f
            canvasOffsetY = 0f
        }
        wasZoomEnabled = isZoomEnabled
    }

    LaunchedEffect(webtoonZoomCommand, zoomCommand, isAnimationEnabled) {
        val command = webtoonZoomCommand ?: zoomCommand?.let { ComposeWebtoonZoomCommand(it.id, it.factor) }
        command?.let { cmd ->
            val animationJob = currentCoroutineContext().job
            webtoonZoomAnimationJob = animationJob
            try {
                animateWebtoonScaleTo(
                    (canvasScale * cmd.factor).coerceIn(minScale, READER_WEBTOON_MAX_ZOOM_SCALE),
                )
            } finally {
                if (webtoonZoomAnimationJob === animationJob) webtoonZoomAnimationJob = null
            }
        }
    }

    /**
     * The single programmatic page navigation entry: scrolls (or animates) to [position]'s
     * page origin. Shared by the `requestedPage` prop effect and the viewport's accessibility
     * actions (improvement plan §5.2: reuse the existing navigation entry).
     */
    fun navigateToPagePosition(position: Int, smooth: Boolean) {
        val scene = activeScene ?: return
        if (position !in pages.indices) return
        val page = pages[position]
        val targetY = scene.resolvePageScrollPosition(PageId(page.stableKey)) ?: return
        webtoonNavigationJob?.cancel()
        webtoonNavigationJob = webtoonNavigationScope.launch {
            val maxScroll = (scene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
            val clampedTargetY = targetY.coerceIn(0f, maxScroll)
            if (smooth && isAnimationEnabled) {
                var previousValue = scrollState.scrollY
                animate(
                    initialValue = scrollState.scrollY,
                    targetValue = clampedTargetY,
                ) { value, _ ->
                    dispatchWebtoonScroll(value - previousValue)
                    previousValue = value
                }
            } else {
                scrollState.snapTo(clampedTargetY)
                updateResourceWindow(scene, clampedTargetY, ViewportMotion.Idle)
            }
        }
    }

    LaunchedEffect(requestedPage, requestedPageSmooth, isAnimationEnabled, hasAppliedInitialPosition) {
        if (!hasAppliedInitialPosition || activeScene == null) return@LaunchedEffect
        val position = requestedPage?.takeIf { it in pages.indices } ?: return@LaunchedEffect
        navigateToPagePosition(position, smooth = requestedPageSmooth)
    }

    var previousWebtoonPageTurnRequest by remember {
        mutableStateOf(webtoonPageTurnRequest)
    }
    LaunchedEffect(
        webtoonPageTurnRequest,
        viewportHeightPx,
        webtoonPageTurnDistanceFraction,
        isAnimationEnabled,
        hasAppliedInitialPosition,
    ) {
        val request = webtoonPageTurnRequest ?: return@LaunchedEffect
        if (!hasAppliedInitialPosition || viewportHeightPx <= 0) return@LaunchedEffect
        val requestDelta = resolveWebtoonPageTurnRequestDelta(previousWebtoonPageTurnRequest, request)
        previousWebtoonPageTurnRequest = request
        val scrollDelta = resolveWebtoonPageTurnDistance(
            viewportHeightPx = viewportHeightPx.toInt(),
            scale = canvasScale,
            delta = requestDelta,
            distanceFraction = webtoonPageTurnDistanceFraction,
        )
        if (!scrollDelta.isFinite() || scrollDelta == 0f) return@LaunchedEffect
        if (isAnimationEnabled) {
            var previousValue = 0f
            animate(
                initialValue = 0f,
                targetValue = scrollDelta,
            ) { value, _ ->
                dispatchWebtoonScroll(value - previousValue)
                previousValue = value
            }
        } else {
            dispatchWebtoonScroll(scrollDelta)
        }
    }

    var previousWebtoonScrollRequest by remember { mutableStateOf<ComposeReaderScrollRequest?>(null) }
    LaunchedEffect(webtoonScrollRequest) {
        webtoonScrollRequest?.let { request ->
            val requestDelta = resolveScrollRequestDelta(previousWebtoonScrollRequest, request)
            previousWebtoonScrollRequest = request
            if (request.smooth && isAnimationEnabled) {
                var previousValue = 0f
                animate(
                    initialValue = 0f,
                    targetValue = requestDelta.toFloat(),
                ) { value, _ ->
                    dispatchWebtoonScroll(value - previousValue)
                    previousValue = value
                }
            } else {
                dispatchWebtoonScroll(requestDelta.toFloat())
            }
        }
    }

    val pullThresholdPx = viewportHeightPx * WEBTOON_PULL_THRESHOLD
    val metricsStore = LocalReaderPageMetricsStore.current
    val metricsObserved = metricsStore?.isObserved?.collectAsState()?.value == true
    if (metricsObserved && metricsStore != null) {
        LaunchedEffect(
            metricsStore,
            activeScene,
            pageMap,
            statusPageId,
            lastReportedPages,
            canvasScale,
            viewportWidthPx,
            viewportHeightPx,
            retainedAssets,
            isCropEnabled,
        ) {
            val currentScene = activeScene ?: return@LaunchedEffect
            if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return@LaunchedEffect
            val anchorY = Snapshot.withoutReadObservation { scrollState.scrollY }
            val vp = ReaderViewport(FloatRect.fromLtwh(0f, anchorY, viewportWidthPx, viewportHeightPx))
            val frame = currentScene.resolve(vp)
            val reportedActiveKey = lastReportedPages?.third
                ?.let { sceneReportedKey(it, pages) }
                ?.let { key -> pages.firstOrNull { it.readerKey == key }?.stableKey }
            val targetId = resolveContinuousSceneMetricsPageId(
                reportedActiveKey = reportedActiveKey,
                statusPageId = statusPageId,
                frameActivePageId = frame.progress.activePageId,
                visiblePageIds = frame.visibleNodes.map { it.pageId },
            ) ?: return@LaunchedEffect
            val node = frame.visibleNodes.firstOrNull { it.pageId == targetId } ?: return@LaunchedEffect
            val pageObj = pageMap[targetId.value] ?: return@LaunchedEffect
            if (pageObj.isChapterBreak) return@LaunchedEffect
            val asset = retainedAssets[targetId]
            val decodedSize = extractSceneDecodedSize(asset)
            val regionDims = (asset as? org.skepsun.kototoro.reader.image.ReaderImageAsset.Tiled)?.grid?.pageSize
            // Tiled regions are measured in the decoded image (the SR output when enhanced); keep its full
            // oriented size so the store can project the region back into original pixel space.
            val regionSourceSize = (asset as? ReaderImageAsset.Tiled)?.grid?.geometry?.orientedSize()
            val isSplit = pageObj.split != org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit.NONE
            val displayedW = kotlin.math.round(node.sceneBounds.width * canvasScale).toInt().coerceAtLeast(1)
            val displayedH = kotlin.math.round(node.sceneBounds.height * canvasScale).toInt().coerceAtLeast(1)
            metricsStore.report(
                ReaderPageResolutionInfo(
                    pageKey = pageObj.readerKey,
                    originalWidthPx = imagePipeline.cachedSourceDimensions(pageObj.readerKey)?.width,
                    originalHeightPx = imagePipeline.cachedSourceDimensions(pageObj.readerKey)?.height,
                    regionWidthPx = if (isCropEnabled || isSplit) regionDims?.width else null,
                    regionHeightPx = if (isCropEnabled || isSplit) regionDims?.height else null,
                    regionSourceWidthPx = regionSourceSize?.width,
                    regionSourceHeightPx = regionSourceSize?.height,
                    displayedWidthPx = displayedW,
                    displayedHeightPx = displayedH,
                    isCropped = isCropEnabled,
                    isSplit = isSplit,
                    decodedWidthPx = decodedSize?.width,
                    decodedHeightPx = decodedSize?.height,
                    rendererName = if (asset is org.skepsun.kototoro.reader.image.ReaderImageAsset.Tiled) {
                        "SceneWebtoonTiled"
                    } else {
                        "SceneWebtoon"
                    },
                ),
            )
        }
    }
    // Lambdas, not local funs: a `::name` reference compares equal across recompositions, so the renderer
    // kept the first one and a pull acted on the chapter state from when the reader opened.
    val handleOverScroll: (Float) -> Unit = overScroll@{ overscrollDeltaY ->
        if (!isPullGestureEnabled || viewportHeightPx <= 0f) return@overScroll
        val availableY = -overscrollDeltaY
        val retracted = pullState.retract(availableY)
        pullState = if (retracted != pullState) {
            retracted
        } else {
            pullState.pullAtBoundary(
                availableY = availableY,
                canScrollBackward = scrollState.scrollY > 0f,
                canScrollForward = scrollState.scrollY < scrollState.maxScrollY,
                maxDistancePx = viewportHeightPx,
            )
        }
    }
    val handleReleaseOverScroll: () -> Unit = release@{
        if (!isPullGestureEnabled) return@release
        when (pullState.release(pullThresholdPx)) {
            WebtoonPullDirection.PREVIOUS -> if (canGoPreviousChapter) onPullChapter(-1)
            WebtoonPullDirection.NEXT -> if (canGoNextChapter) onPullChapter(1)
            null -> Unit
        }
        pullState = WebtoonPullState()
    }



    // Wire anchor compensation whenever an exact asset dimension is resolved
    DisposableEffect(adapter, activeScene) {
        if (activeScene != null) {
            adapter.onAssetLoaded = { pageId, asset ->
                val exactSize = when (asset) {
                    is ReaderImageAsset.ComposeImage -> IntSize(asset.imageBitmap.width, asset.imageBitmap.height)
                    is ReaderImageAsset.AndroidBitmap -> IntSize(asset.bitmap.width, asset.bitmap.height)
                    is ReaderImageAsset.Animated -> IntSize(asset.width, asset.height)
                    is ReaderImageAsset.Tiled -> asset.grid.pageSize
                    else -> null
                }
                if (exactSize != null) {
                    val vp = ReaderViewport(
                        FloatRect.fromLtwh(0f, scrollState.scrollY, viewportWidthPx, viewportHeightPx),
                    )
                    val compensation = activeScene.updatePageHint(
                        pageId = pageId,
                        newHint = PageGeometryHint.Exact(exactSize.width, exactSize.height),
                        currentViewport = vp,
                    )
                    if (viewportHeightPx > 0f) {
                        scrollState.maxScrollY = (activeScene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
                    }
                    if (compensation != null && compensation.deltaY != 0f) {
                        scrollState.snapBy(compensation.deltaY)
                    }
                    // Let the chapter-average ratio converge the still-loading placeholders
                    // toward their real size.
                    currentRatioEstimator.value.onDecoded(exactSize.width, exactSize.height)?.let(::applyRatioRelayout)
                    // Immediately refresh resource window so newly visible pages from contraction are acquired
                    updateResourceWindow(activeScene, scrollState.scrollY, currentMotion)
                }
            }
        }
        onDispose {
            adapter.onAssetLoaded = null
        }
    }

    // 150ms Zoom settle signal to trigger multi-LOD progressive replacement
    LaunchedEffect(adapter, canvasScale, canvasOffsetX, canvasOffsetY, scrollState.scrollY, activeScene) {
        if (activeScene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
            delay(150)
            val layoutHeight = resolveWebtoonLayoutViewportHeight(viewportHeightPx.toInt(), canvasScale)
            val visibleBounds = SceneImagePresentationCoordinator.computeVisibleBounds(
                viewportWidth = viewportWidthPx,
                viewportHeight = viewportHeightPx,
                scrollOffset = scrollState.scrollY,
                isHorizontal = false,
                canvasScale = canvasScale,
                canvasOffsetX = canvasOffsetX,
                canvasOffsetY = canvasOffsetY,
                totalSceneExtent = activeScene.totalSceneHeight,
                totalCrossExtent = viewportWidthPx,
                effectiveViewportHeight = layoutHeight.toFloat(),
            )
            adapter.onCameraSettled(
                SceneImagePresentationCoordinator.createCameraSnapshot(canvasScale, visibleBounds),
                scene = activeScene,
            )
        }
    }

    // Initial positioning and viewport priming
    LaunchedEffect(adapter, activeScene, viewportWidthPx, viewportHeightPx) {
        if (activeScene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
            if (!hasAppliedInitialPosition) {
                val maxScroll = (activeScene.totalSceneHeight - viewportHeightPx).coerceAtLeast(0f)
                scrollState.maxScrollY = maxScroll
                val targetY = initialTargetScrollY.coerceIn(0f, maxScroll)
                scrollState.snapTo(targetY)
                hasAppliedInitialPosition = true
            }
            updateResourceWindow(activeScene, scrollState.scrollY, ViewportMotion.Idle)
        }
    }

    // Stable viewport semantics (improvement plan §5.2): the node describes the settled page
    // window — never the per-frame scroll offset — and offers previous/next page (plus
    // chapter, where supported) custom actions reusing [navigateToPagePosition] and
    // [onPullChapter]. The first/last page simply does not offer the impossible action.
    val settledPages = remember(lastReportedPages) {
        lastReportedPages?.let { (lowerKey, upperKey, _) ->
            val lowerIndex = pages.indexOfFirst { it.readerKey == lowerKey }
            val upperIndex = pages.indexOfFirst { it.readerKey == upperKey }
            if (lowerIndex >= 0 && upperIndex >= 0) SceneSettledPages(lowerIndex, upperIndex) else null
        }
    }

    fun settledLowerIndex(): Int = lastReportedPages?.first?.let { key ->
        pages.indexOfFirst { it.readerKey == key }
    } ?: -1

    fun settledUpperIndex(): Int = lastReportedPages?.second?.let { key ->
        pages.indexOfFirst { it.readerKey == key }
    } ?: -1

    val viewportActions = SceneReaderViewportActions(
        canPreviousPage = settledLowerIndex() > 0,
        canNextPage = settledUpperIndex() in 0 until pages.lastIndex,
        onPreviousPage = {
            val lower = settledLowerIndex()
            if (lower > 0) navigateToPagePosition(lower - 1, smooth = true)
        },
        onNextPage = {
            val upper = settledUpperIndex()
            if (upper in 0 until pages.lastIndex) navigateToPagePosition(upper + 1, smooth = true)
        },
        canPreviousChapter = canGoPreviousChapter,
        canNextChapter = canGoNextChapter,
        onPreviousChapter = { onPullChapter(-1) },
        onNextChapter = { onPullChapter(1) },
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .sceneReaderViewportSemantics(
                testTag = SceneReaderViewportSemantics.WEBTOON_VIEWPORT_TEST_TAG,
                totalPages = pages.size,
                settled = settledPages,
                actions = viewportActions,
            )
            .background(Color(readerBackgroundColor))
            .onSizeChanged { size ->
                viewportWidthPx = size.width.toFloat()
                viewportHeightPx = size.height.toFloat()
            }
            // Claim a double-tap drag before the zoomed canvas can interpret it as a pan.
            .pointerInput(isZoomEnabled, defaultScale, reverseDoubleTapDrag) {
                if (isZoomEnabled) {
                    var lastTapUpAt = 0L
                    var lastTapPosition: Offset? = null
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val previousPosition = lastTapPosition
                        val isDoubleTapCandidate = isTapGridDoubleTapCandidate(
                            previousPosition = previousPosition,
                            previousTapAt = lastTapUpAt,
                            position = down.position,
                            now = down.uptimeMillis,
                            minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                            timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                            doubleTapSlop = doubleTapSlop,
                        )
                        if (isDoubleTapCandidate) {
                            lastTapPosition = null
                            webtoonZoomAnimationJob?.cancel()
                            isZoomGestureActive = true
                            val tapped = try {
                                awaitReaderDoubleTapDrag(
                                    down = down,
                                    viewportHeight = viewportHeightPx,
                                    startingScale = canvasScale,
                                    scaleRange = minScale..READER_WEBTOON_MAX_ZOOM_SCALE,
                                    reverseDirection = reverseDoubleTapDrag,
                                    onScale = { applyCanvasScaleAtFocus(it, down.position) },
                                )
                            } finally {
                                isZoomGestureActive = false
                            }
                            if (tapped) {
                                val baseScale = defaultScale.coerceIn(minScale, 1f)
                                val targetScale = if (kotlin.math.abs(canvasScale - baseScale) > 0.001f) {
                                    baseScale
                                } else {
                                    2f
                                }
                                webtoonZoomAnimationJob = zoomAnimationScope.launch {
                                    animateWebtoonScaleTo(targetScale, focus = down.position)
                                }
                            }
                            return@awaitEachGesture
                        }
                        var moved = false
                        var eventTime = down.uptimeMillis
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.isConsumed }) {
                                moved = true
                            }
                            event.changes.maxByOrNull { it.uptimeMillis }?.let { eventTime = it.uptimeMillis }
                            if (event.changes.count { it.pressed } >= 2) {
                                moved = true
                            } else if (event.changes.any { it.pressed }) {
                                val currentPosition = event.changes.firstOrNull { it.pressed }?.position
                                if (currentPosition != null &&
                                    hasExceededWebtoonTapSlop(
                                        start = down.position,
                                        current = currentPosition,
                                        touchSlop = viewConfiguration.touchSlop,
                                    )
                                ) {
                                    moved = true
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        val heldTooLong =
                            eventTime - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                        if (moved || heldTooLong) {
                            lastTapPosition = null
                            return@awaitEachGesture
                        }
                        lastTapPosition = down.position
                        lastTapUpAt = eventTime
                    }
                }
            }
            .pointerInput(isZoomEnabled) {
                if (isZoomEnabled) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        webtoonFlingJob?.cancel()
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)
                        var singlePointerTransformed = false
                        var hadMultiplePointers = false
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    hadMultiplePointers = true
                                    isZoomGestureActive = true
                                    event.changes.forEach { it.consume() }
                                    webtoonZoomAnimationJob?.cancel()
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    if (centroid.x.isFinite() && centroid.y.isFinite() &&
                                        pan.x.isFinite() && pan.y.isFinite() && zoom.isFinite()
                                    ) {
                                        val previousScale = canvasScale
                                        val nextScale = (previousScale * zoom)
                                            .coerceIn(minScale, READER_WEBTOON_MAX_ZOOM_SCALE)
                                        applyCanvasScaleAtFocus(nextScale, centroid, isTransformGesture = true)
                                        applyCanvasPan(pan, isTransformGesture = true)
                                    }
                                } else if (pressedCount == 1 && canvasScale > 1f) {
                                    if (event.changes.any { it.isConsumed }) continue
                                    val change = event.changes.first { it.pressed }
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val pan = event.calculatePan()
                                    if (pan.x.isFinite() && pan.y.isFinite()) {
                                        isZoomGestureActive = true
                                        applyCanvasPan(pan, isTransformGesture = false)
                                        event.changes.forEach { it.consume() }
                                        singlePointerTransformed = true
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isZoomGestureActive = false
                        }
                        if (shouldFlingAfterTransform(singlePointerTransformed, hadMultiplePointers)) {
                            webtoonFlingJob?.cancel()
                            webtoonFlingJob = zoomAnimationScope.launch {
                                val job = kotlin.coroutines.coroutineContext[Job]
                                isCanvasFlinging = true
                                try {
                                    flingCanvas(velocityTracker.calculateVelocity())
                                } finally {
                                    if (webtoonFlingJob === job) {
                                        isCanvasFlinging = false
                                    }
                                }
                            }
                        }
                    }
                }
            },
    ) {
        val canvasWidth = if (canvasScale < 1f) maxWidth / canvasScale else maxWidth
        val canvasHeight = if (canvasScale < 1f) maxHeight / canvasScale else maxHeight
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .requiredSize(
                    width = canvasWidth,
                    height = canvasHeight,
                )
                // H2 companion: report the canvas limits once, so DecodePlanner can decide the bitmap
                // allocation for this host too. Without it the plane answers SOFTWARE on every page and
                // the verdict can never be HARDWARE, whatever the device can do.
                .drawWithContent {
                    // Geometry can change between the first draw and the first asset; same guard as the paged host.
                    if (!rendererCapabilitiesReported) {
                        val nativeCanvas = drawContext.canvas.nativeCanvas
                        val maxWidth = nativeCanvas.maximumBitmapWidth
                        val maxHeight = nativeCanvas.maximumBitmapHeight
                        if (maxWidth > 0 && maxHeight > 0) {
                            rendererCapabilitiesReported = true
                            adapter.setRendererCapabilities(
                                RendererCapabilities.Resolved(
                                    maxDrawableWidthPx = maxWidth,
                                    maxDrawableHeightPx = maxHeight,
                                ),
                            )
                        }
                    }
                    drawContent()
                }
                .graphicsLayer {
                    alpha = if (hasAppliedInitialPosition) 1f else 0f
                    scaleX = canvasScale
                    scaleY = canvasScale
                    translationX = canvasOffsetX
                    translationY = canvasOffsetY
                    transformOrigin = TransformOrigin.Center
                },
        ) {
            if (activeScene != null) {
                val webtoonLoadingOverlays = remember(
                    activeScene,
                    lastReportedPages,
                    viewportWidthPx,
                    viewportHeightPx,
                    retainedAssets,
                ) {
                    if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) {
                        AnchoredLoadingOverlays(0f, emptyList())
                    } else {
                        // Anchor snapshot taken WITHOUT observing the scroll offset: composition
                        // stays unsubscribed from per-frame scroll (the renderer scrolls in the
                        // draw phase); the overlays track it at the layer phase instead, and the
                        // anchor is re-taken when the settled window or retained assets change.
                        val anchorY = Snapshot.withoutReadObservation { scrollState.scrollY }
                        val vWidth = viewportWidthPx
                        val vHeight = viewportHeightPx
                        // Resolve with leading/trailing margin so pages scrolled into view
                        // mid-flight already carry an anchored overlay that stays glued to
                        // their placeholder rect.
                        val margin = vHeight * LOADING_OVERLAY_MARGIN_VIEWPORTS
                        val vp = ReaderViewport(
                            FloatRect.fromLtwh(0f, anchorY - margin, vWidth, vHeight + margin * 2f),
                        )
                        val frame = activeScene.resolve(vp)
                        val items = mutableListOf<AnchoredLoadingOverlay>()
                        for (node in frame.visibleNodes) {
                            if (retainedAssets[node.pageId] == null) {
                                // Fixed to the page, not to its visible slice, so a re-anchor
                                // never moves an overlay and a long page always shows one.
                                val cx = (node.sceneBounds.left + node.sceneBounds.right) / 2f
                                resolvePlaceholderIndicatorCenters(
                                    pageStart = node.sceneBounds.top - anchorY,
                                    pageExtent = node.sceneBounds.height,
                                    viewportExtent = vHeight,
                                ).forEachIndexed { slot, cy ->
                                    if (cy in -margin..(vHeight + margin)) {
                                        items.add(AnchoredLoadingOverlay(node.pageId, slot, cx, cy))
                                    }
                                }
                            }
                        }
                        AnchoredLoadingOverlays(anchorY, items)
                    }
                }

                ComposeSceneRenderer(
                    scene = activeScene,
                    scrollState = scrollState,
                    placeholderColor = Color(readerBackgroundColor),
                    imageColorFilter = imageColorFilter,
                    scalingConfig = scalingConfig,
                    canvasScale = canvasScale,
                    isZoomInteracting = isZoomGestureActive || isZoomAnimating || isCanvasFlinging,
                    readerAssetProvider = { id ->
                        retainedAssets[id]
                    },
                    tileStore = adapter.tileStore,
                    onScrollProgressChanged = { currentY, _ ->
                        updateResourceWindow(activeScene, currentY, currentMotion)
                    },
                    onMotionChanged = { motion ->
                        currentMotion = motion
                        AdaptiveRefreshRateHelper.applyPreference(view, motion)
                        if (motion.isIdle) {
                            updateResourceWindow(activeScene, scrollState.scrollY, motion)
                        }
                    },
                    onOverScroll = handleOverScroll,
                    onReleaseOverScroll = handleReleaseOverScroll,
                    modifier = Modifier.fillMaxSize().bubbleLookupSurface { area ->
                        val frame = activeScene.resolve(ReaderViewport(FloatRect.fromLtwh(0f, scrollState.scrollY, activeScene.availableWidth.toFloat(), viewportHeightPx)))
                        val dx = ((viewportWidthPx - activeScene.availableWidth) / 2f).coerceAtLeast(0f)
                        val dy = -scrollState.scrollY
                        frame.visibleNodes.mapNotNull { node ->
                            val b = node.sceneBounds
                            sceneBubblePage(area, Rect(b.left + dx, b.top + dy,
                                b.right + dx, b.bottom + dy), pageMap[node.pageId.value], retainedAssets[node.pageId],
                                isCropEnabled, imagePipeline)
                        }.singleOrNull()
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clipToBounds(),
                    ) {
                        for ((pageId, slot, centerX, centerY) in webtoonLoadingOverlays.items) {
                            key(pageId, slot) {
                                CenteredOverlay(
                                    centerX = centerX,
                                    centerY = centerY,
                                    modifier = Modifier.loadingOverlayVerticalAnchor(
                                        webtoonLoadingOverlays.anchorScroll,
                                        scrollState,
                                    ),
                                ) {
                                    val breakPage = pageMap[pageId.value]?.takeIf { it.isChapterBreak }
                                    if (breakPage != null) {
                                        SceneChapterBreakOverlay(breakPage, viewportWidthPx, viewportHeightPx, SCENE_BREAK_STRIP_FRACTION, false)
                                    } else {
                                        SceneReaderPageLoadOverlay(
                                            pipeline = adapter,
                                            pageId = pageId,
                                            page = pageLookup(pageId),
                                            onRetryError = onRetryError,
                                            onShowErrorDetails = onShowErrorDetails,
                                            resolveErrorStringId = resolveErrorStringId,
                                            onRetry = { coroutineScope.launch { adapter.retryAsset(pageId) } },
                                            unresolvedIsLoading = true,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullState.topDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoPreviousChapter) R.string.pull_to_prev_chapter else R.string.pull_top_no_prev),
            modifier = Modifier.align(Alignment.TopCenter),
        )
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullState.bottomDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoNextChapter) R.string.pull_to_next_chapter else R.string.pull_bottom_no_next),
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

internal fun createInitialScenePageHints(
    pages: List<ReaderPage>,
    adapter: KototoroImagePipelineAdapter? = null,
    defaultRatio: Float = 1.0f,
    unknownPageRatio: Float? = null,
    breakHint: PageGeometryHint? = null,
): List<Pair<PageId, PageGeometryHint>> {
    return pages.map { page ->
        val pageId = PageId(page.stableKey)
        if (page.isChapterBreak && breakHint != null) return@map pageId to breakHint
        val cachedDims = adapter?.probeCachedDimensions(pageId)
        val hint = if (cachedDims != null) {
            PageGeometryHint.Exact(cachedDims.width, cachedDims.height)
        } else if (unknownPageRatio != null && unknownPageRatio > 0f && unknownPageRatio.isFinite()) {
            // Chapter-average ratio of the already decoded pages: the placeholder matches the
            // real image size as soon as the chapter's ratio has converged (see
            // [ReaderChapterRatioEstimator]).
            PageGeometryHint.AspectRatio(unknownPageRatio)
        } else {
            PageGeometryHint.Estimated(ratio = defaultRatio)
        }
        pageId to hint
    }
}

@Composable
private fun CenteredOverlay(
    centerX: Float,
    centerY: Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier,
    ) { measurables, constraints ->
        val placeable = measurables.firstOrNull()?.measure(
            constraints.copy(minWidth = 0, minHeight = 0)
        )
        val w = placeable?.width ?: 0
        val h = placeable?.height ?: 0
        val left = (centerX - w / 2f).roundToInt()
        val top = (centerY - h / 2f).roundToInt()
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable?.place(left, top)
        }
    }
}
