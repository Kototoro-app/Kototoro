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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.HorizontalReaderScene
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageGeometryHint
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ReaderCameraSnapshot
import org.skepsun.kototoro.reader.core.ReaderChapterRatioEstimator
import org.skepsun.kototoro.reader.core.ReaderPrediction
import org.skepsun.kototoro.reader.core.ReaderPredictionConfig
import org.skepsun.kototoro.reader.core.ReaderViewport
import org.skepsun.kototoro.reader.core.SceneReadingDirection
import org.skepsun.kototoro.reader.core.SceneResourceWindowRequest
import org.skepsun.kototoro.reader.core.ViewportMotion
import org.skepsun.kototoro.reader.image.RendererCapabilities
import org.skepsun.kototoro.reader.image.KototoroImagePipelineAdapter
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import org.skepsun.kototoro.reader.image.ReaderImageLoadState
import org.skepsun.kototoro.reader.image.ReaderImagePipeline
import org.skepsun.kototoro.reader.render.arr.AdaptiveRefreshRateHelper
import org.skepsun.kototoro.reader.render.compose.ComposeHorizontalSceneRenderer
import org.skepsun.kototoro.reader.render.compose.SceneImagePresentationCoordinator
import org.skepsun.kototoro.reader.render.compose.resolvePlaceholderIndicatorCenters
import org.skepsun.kototoro.reader.render.compose.rememberComposeScenePrimaryScrollState
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import kotlin.math.roundToInt

private const val HORIZONTAL_PULL_THRESHOLD = 0.18f

internal data class HorizontalPullState(
    val startDistancePx: Float = 0f,
    val endDistancePx: Float = 0f,
)

/**
 * End-to-end Horizontal Continuous reader composable driven by the decoupled Reader Scene Engine (ADR 0002).
 *
 * Integrates:
 * - [HorizontalReaderScene] for pure geometric layout, anchored correction, LTR/RTL reading direction.
 * - [ReaderPrediction] for lookahead prefetching based on [ViewportMotion].
 * - [KototoroImagePipelineAdapter] for resource fetching and deduplicated image decoding.
 * - [ComposeHorizontalSceneRenderer] for Draw-phase rendering bypassing Composition/Layout.
 */
@Composable
fun ComposeSceneHorizontalReader(
    pages: List<ReaderPage>,
    initialPage: Int,
    initialScroll: Int,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    readingDirection: SceneReadingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
    onPagesChanged: (lowerKey: Long, upperKey: Long, activeKey: Long) -> Unit,
    onInternalScrollChanged: (page: ReaderPage, scroll: Int) -> Unit,
    requestedPage: Int? = null,
    requestedPageSmooth: Boolean = false,
    horizontalScrollRequest: ComposeReaderScrollRequest? = null,
    zoomCommand: ComposeReaderZoomCommand? = null,
    isZoomEnabled: Boolean = false,
    defaultScale: Float = 1f,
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
        { id -> currentPageMap.value[id.value]?.takeUnless { it.isChapterBreak } }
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

    val scene = remember(viewportWidthPx, viewportHeightPx, pageGapPx, readingDirection) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) null
        else {
            HorizontalReaderScene(
                availableHeight = viewportHeightPx.toInt(),
                defaultViewportWidth = viewportWidthPx.toInt().coerceAtLeast(1000),
                initialPages = createInitialScenePageHints(
                    pages,
                    adapter,
                    breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = true),
                ),
                pageSpacingPx = pageGapPx,
                readingDirection = readingDirection,
            )
        }
    }

    val initialPosition = remember(pages, initialPage) {
        initialPage.coerceIn(pages.indices)
    }
    val initialTargetScrollX = remember(scene, initialPosition, initialScroll, viewportWidthPx) {
        if (scene != null && initialPosition in pages.indices && viewportWidthPx > 0f) {
            val targetPage = pages[initialPosition]
            scene.resolveViewportOriginForPage(
                pageId = PageId(targetPage.stableKey),
                viewportExtent = viewportWidthPx,
                intraPageOffset = initialScroll.toFloat(),
            ) ?: 0f
        } else {
            0f
        }
    }
    val initialMaxScroll = remember(scene, viewportWidthPx) {
        if (scene != null && viewportWidthPx > 0f) {
            (scene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
        } else {
            Float.MAX_VALUE
        }
    }
    val scrollState = rememberComposeScenePrimaryScrollState(
        initialOffset = initialTargetScrollX,
        maxOffset = initialMaxScroll,
        key = scene,
    )
    var hasAppliedInitialPosition by remember { mutableStateOf(false) }
    var rendererCapabilitiesReported by remember(adapter) { mutableStateOf(false) }
    val retainedAssets by adapter.assets.collectAsStateWithLifecycle()
    var currentMotion by remember { mutableStateOf(ViewportMotion.Idle) }
    var lastReportedPages by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    var statusPageId by remember { mutableStateOf(PageId(pages[initialPosition].stableKey)) }

    var pullState by remember { mutableStateOf(HorizontalPullState()) }
    var canvasScale by remember(defaultScale) { mutableFloatStateOf(defaultScale.coerceIn(0.5f, 1f)) }
    var canvasOffsetX by remember { mutableFloatStateOf(0f) }
    var canvasOffsetY by remember { mutableFloatStateOf(0f) }
    val zoomAnimationScope = rememberCoroutineScope()
    var isZoomGestureActive by remember { mutableStateOf(false) }
    var isZoomAnimating by remember { mutableStateOf(false) }
    var isCanvasFlinging by remember { mutableStateOf(false) }
    val reverseDoubleTapDrag = LocalReverseReaderDoubleTapDrag.current
    val doubleTapSlop = remember(context) {
        ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    }
    val flingDecay = FloatExponentialDecaySpec()
    var zoomAnimationJob by remember { mutableStateOf<Job?>(null) }
    var zoomFlingJob by remember { mutableStateOf<Job?>(null) }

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

    fun updateResourceWindow(
        currentScene: HorizontalReaderScene,
        currentX: Float,
        motion: ViewportMotion,
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
        val vp = ReaderViewport(FloatRect.fromLtwh(currentX, 0f, viewportWidthPx, viewportHeightPx))
        val frame = currentScene.resolve(vp)

        val progress = frame.progress
        progress.activePageId?.let { statusPageId = it }
        val lowerId = progress.lowerPageId
        val upperId = progress.upperPageId
        val activeId = progress.activePageId
        if (lowerId != null && upperId != null && activeId != null && hasAppliedInitialPosition) {
            val lowerKey = readerKeyOf(lowerId)
            val upperKey = readerKeyOf(upperId)
            val activeKey = readerKeyOf(activeId)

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

        val activeAdapter = currentAdapter.value
        currentResourceWindowPlanner.value.plan(
            SceneResourceWindowRequest(scene = currentScene, frame = frame, motion = motion),
        )?.let {
            activeAdapter.updateResourceWindow(it)
        }

        SceneImagePresentationCoordinator.coordinateVisibleTiles(frame, activeAdapter)
    }

    // Keyed on the launch position too: a window expansion landing before it is applied must replay.
    LaunchedEffect(pages, scene, hasAppliedInitialPosition) {
        if (scene != null && hasAppliedInitialPosition) {
            val currentVp = ReaderViewport(
                FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, viewportHeightPx),
            )
            val newHints = createInitialScenePageHints(
                pages,
                adapter,
                unknownPageRatio = ratioEstimator.convergedRatio,
                breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = true),
            )
            val compensation = scene.updatePages(newHints, currentVp)
            if (viewportWidthPx > 0f) {
                scrollState.maxOffset = (scene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
            }
            if (compensation != null) {
                if (compensation.deltaX != 0f) {
                    scrollState.snapBy(compensation.deltaX)
                }
            } else if (initialPosition in pages.indices) {
                val targetPage = pages[initialPosition]
                val newOrigin = scene.resolveViewportOriginForPage(
                    PageId(targetPage.stableKey),
                    viewportExtent = viewportWidthPx,
                    intraPageOffset = initialScroll.toFloat(),
                ) ?: 0f
                val targetScroll = newOrigin.coerceIn(0f, scrollState.maxOffset)
                scrollState.snapTo(targetScroll)
            }
            updateResourceWindow(scene, scrollState.offset, currentMotion)
            adapter.reloadChangedPages()
        }
    }

    /**
     * Applies a chapter-average aspect ratio to the still-unknown pages: their placeholder
     * geometry then matches the real image size, and [HorizontalReaderScene.updatePages] keeps
     * the exact geometries and the active page's visual anchor stable.
     */
    fun applyRatioRelayout(ratio: Float) {
        val currentScene = activeScene ?: return
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f || !hasAppliedInitialPosition) return
        val currentVp = ReaderViewport(
            FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, viewportHeightPx),
        )
        val newHints = createInitialScenePageHints(
            currentPages.value,
            adapter,
            unknownPageRatio = ratio,
            breakHint = sceneStripBreakHint(viewportWidthPx, viewportHeightPx, breakDensity, horizontal = true),
        )
        val compensation = currentScene.updatePages(newHints, currentVp)
        scrollState.maxOffset = (currentScene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
        if (compensation != null && compensation.deltaX != 0f) {
            scrollState.snapBy(compensation.deltaX)
        }
        updateResourceWindow(currentScene, scrollState.offset, currentMotion)
    }

    fun dispatchHorizontalScroll(deltaPx: Float) {
        if (deltaPx.isFinite() && deltaPx != 0f && activeScene != null && viewportWidthPx > 0f) {
            val maxScroll = (activeScene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
            scrollState.maxOffset = maxScroll
            val newScroll = (scrollState.offset + deltaPx).coerceIn(0f, maxScroll)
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
        dispatchHorizontalScroll(
            resolveWebtoonGestureBoundaryHandoff(
                scale = canvasScale,
                desiredY = desiredX,
                boundedY = bounded.x,
                isTransformGesture = isTransformGesture,
            ).toFloat(),
        )
    }

    fun applyCanvasScaleAtFocus(
        nextScale: Float,
        focus: Offset,
        isTransformGesture: Boolean = false,
    ) {
        if (!nextScale.isFinite() || !focus.x.isFinite() || !focus.y.isFinite()) return
        val previousScale = canvasScale
        val safeScale = previousScale.coerceAtLeast(0.01f)
        val centerX = viewportWidthPx / 2f
        val centerY = viewportHeightPx / 2f
        val focusedContentX = centerX + (focus.x - canvasOffsetX - centerX) / safeScale
        val focusedContentY = centerY + (focus.y - canvasOffsetY - centerY) / safeScale

        val desiredOffset = Offset(
            x = focus.x - (centerX + nextScale * (focusedContentX - centerX)),
            y = focus.y - (centerY + nextScale * (focusedContentY - centerY)),
        )
        canvasScale = nextScale
        val bounded = clampCanvasOffset(nextScale, desiredOffset.x, desiredOffset.y)
        canvasOffsetX = bounded.x
        canvasOffsetY = bounded.y
    }

    suspend fun animateHorizontalScaleTo(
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

    suspend fun flingCanvas(velocity: Velocity) {
        if (canvasScale <= 1f || maxOf(kotlin.math.abs(velocity.x), kotlin.math.abs(velocity.y)) < 50f) return
        isZoomAnimating = true
        try {
            coroutineScope {
                launch {
                    var previousValue = canvasOffsetX
                    animateDecay(canvasOffsetX, velocity.x, flingDecay) { value, _ ->
                        val desiredX = canvasOffsetX + (value - previousValue)
                        val bounded = clampCanvasOffset(canvasScale, desiredX, canvasOffsetY)
                        canvasOffsetX = bounded.x
                        dispatchHorizontalScroll(resolveWebtoonBoundaryHandoff(canvasScale, desiredX, bounded.x).toFloat())
                        previousValue = value
                    }
                }
                launch {
                    animateDecay(canvasOffsetY, velocity.y, flingDecay) { value, _ ->
                        canvasOffsetY = clampCanvasOffset(canvasScale, canvasOffsetX, value).y
                    }
                }
            }
        } finally {
            isZoomAnimating = false
        }
    }

    /**
     * The single programmatic page navigation entry: scrolls (or animates) to [position]'s
     * page origin. Shared by the `requestedPage` prop effect and the viewport's accessibility
     * actions (improvement plan §5.2: reuse the existing navigation entry).
     */
    fun navigateToPagePosition(position: Int, smooth: Boolean) {
        val scene = activeScene ?: return
        if (viewportWidthPx <= 0f || position !in pages.indices) return
        val targetPage = pages[position]
        val targetOrigin = scene.resolveViewportOriginForPage(
            pageId = PageId(targetPage.stableKey),
            viewportExtent = viewportWidthPx,
        ) ?: 0f
        val clampedTarget = targetOrigin.coerceIn(0f, scrollState.maxOffset)
        zoomAnimationJob?.cancel()
        zoomAnimationJob = zoomAnimationScope.launch {
            if (smooth && isAnimationEnabled) {
                var previousValue = scrollState.offset
                animate(
                    initialValue = scrollState.offset,
                    targetValue = clampedTarget,
                ) { value, _ ->
                    val delta = value - previousValue
                    scrollState.snapTo(value)
                    previousValue = value
                    updateResourceWindow(scene, value, ViewportMotion(velocityX = delta * 60f, velocityY = 0f))
                }
                updateResourceWindow(scene, clampedTarget, ViewportMotion.Idle)
            } else {
                scrollState.snapTo(clampedTarget)
                updateResourceWindow(scene, clampedTarget, ViewportMotion.Idle)
            }
        }
    }

    // Programmatic page navigation
    var previousRequestedPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(requestedPage, activeScene) {
        if (requestedPage != null && requestedPage != previousRequestedPage && activeScene != null && viewportWidthPx > 0f) {
            previousRequestedPage = requestedPage
            val targetPage = pages.getOrNull(requestedPage)
            if (targetPage != null) {
                navigateToPagePosition(requestedPage!!, smooth = requestedPageSmooth)
            }
        }
    }

    // Programmatic zoom (the reader chrome's zoom in/out controls).
    LaunchedEffect(zoomCommand, isAnimationEnabled) {
        val command = zoomCommand ?: return@LaunchedEffect
        val animationJob = currentCoroutineContext().job
        zoomAnimationJob = animationJob
        try {
            animateHorizontalScaleTo(
                (canvasScale * command.factor).coerceIn(0.5f, READER_WEBTOON_MAX_ZOOM_SCALE),
            )
        } finally {
            if (zoomAnimationJob === animationJob) zoomAnimationJob = null
        }
    }

    val pullThresholdPx = viewportWidthPx * HORIZONTAL_PULL_THRESHOLD
    // Lambdas, not local funs: a `::name` reference compares equal across recompositions, so the renderer
    // kept the first one and a pull acted on the chapter state from when the reader opened.
    val handleOverScroll: (Float) -> Unit = overScroll@{ overscrollDeltaX ->
        if (!isPullGestureEnabled || viewportWidthPx <= 0f) return@overScroll
        val isRtl = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
        // In LTR: overscrollDeltaX < 0 is pulling at start (prev), > 0 is pulling at end (next)
        // In RTL: overscrollDeltaX > 0 is pulling at start (prev), < 0 is pulling at end (next)
        val pullDelta = if (isRtl) overscrollDeltaX else -overscrollDeltaX
        pullState = if (pullDelta > 0f) {
            pullState.copy(startDistancePx = (pullState.startDistancePx + pullDelta).coerceAtMost(viewportWidthPx), endDistancePx = 0f)
        } else if (pullDelta < 0f) {
            pullState.copy(startDistancePx = 0f, endDistancePx = (pullState.endDistancePx - pullDelta).coerceAtMost(viewportWidthPx))
        } else {
            pullState
        }
    }

    val handleReleaseOverScroll: () -> Unit = release@{
        if (!isPullGestureEnabled) return@release
        if (pullState.startDistancePx >= pullThresholdPx) {
            if (canGoPreviousChapter) onPullChapter(-1)
        } else if (pullState.endDistancePx >= pullThresholdPx) {
            if (canGoNextChapter) onPullChapter(1)
        }
        pullState = HorizontalPullState()
    }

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
                        FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, viewportHeightPx),
                    )
                    val compensation = activeScene.updatePageHint(
                        pageId = pageId,
                        newHint = PageGeometryHint.Exact(exactSize.width, exactSize.height),
                        currentViewport = vp,
                    )
                    if (viewportWidthPx > 0f) {
                        scrollState.maxOffset = (activeScene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
                    }
                    if (compensation != null && compensation.deltaX != 0f) {
                        scrollState.snapBy(compensation.deltaX)
                    }
                    // Let the chapter-average ratio converge the still-loading placeholders
                    // toward their real size.
                    currentRatioEstimator.value.onDecoded(exactSize.width, exactSize.height)?.let(::applyRatioRelayout)
                    updateResourceWindow(activeScene, scrollState.offset, currentMotion)
                }
            }
        }
        onDispose {
            adapter.onAssetLoaded = null
        }
    }

    // 150ms Zoom settle signal to trigger multi-LOD progressive replacement
    LaunchedEffect(adapter, canvasScale, canvasOffsetX, canvasOffsetY, scrollState.offset, activeScene) {
        if (activeScene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
            delay(150)
            val visibleBounds = SceneImagePresentationCoordinator.computeVisibleBounds(
                viewportWidth = viewportWidthPx,
                viewportHeight = viewportHeightPx,
                scrollOffset = scrollState.offset,
                isHorizontal = true,
                canvasScale = canvasScale,
                canvasOffsetX = canvasOffsetX,
                canvasOffsetY = canvasOffsetY,
                totalSceneExtent = activeScene.totalSceneWidth,
                totalCrossExtent = activeScene.availableHeight.toFloat(),
            )
            adapter.onCameraSettled(
                SceneImagePresentationCoordinator.createCameraSnapshot(canvasScale, visibleBounds),
                scene = activeScene,
            )
        }
    }

    // Initial positioning and viewport priming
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
            val anchorX = Snapshot.withoutReadObservation { scrollState.offset }
            val vp = ReaderViewport(
                FloatRect.fromLtwh(anchorX, 0f, viewportWidthPx, currentScene.availableHeight.toFloat()),
            )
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
                        "SceneHorizontalTiled"
                    } else {
                        "SceneHorizontal"
                    },
                ),
            )
        }
    }

    LaunchedEffect(adapter, activeScene, viewportWidthPx, viewportHeightPx) {
        if (activeScene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
            if (!hasAppliedInitialPosition) {
                val maxScroll = (activeScene.totalSceneWidth - viewportWidthPx).coerceAtLeast(0f)
                scrollState.maxOffset = maxScroll
                val targetX = initialTargetScrollX.coerceIn(0f, maxScroll)
                scrollState.snapTo(targetX)
                hasAppliedInitialPosition = true
            }
            updateResourceWindow(activeScene, scrollState.offset, ViewportMotion.Idle)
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
                testTag = SceneReaderViewportSemantics.HORIZONTAL_VIEWPORT_TEST_TAG,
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
                        val isDoubleTapCandidate = isTapGridDoubleTapCandidate(
                            previousPosition = lastTapPosition,
                            previousTapAt = lastTapUpAt,
                            position = down.position,
                            now = down.uptimeMillis,
                            minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                            timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                            doubleTapSlop = doubleTapSlop,
                        )
                        if (isDoubleTapCandidate) {
                            lastTapPosition = null
                            zoomAnimationJob?.cancel()
                            isZoomGestureActive = true
                            val tapped = try {
                                awaitReaderDoubleTapDrag(
                                    down = down,
                                    viewportHeight = viewportHeightPx,
                                    startingScale = canvasScale,
                                    scaleRange = 0.5f..READER_MAX_ZOOM_SCALE,
                                    reverseDirection = reverseDoubleTapDrag,
                                    onScale = { applyCanvasScaleAtFocus(it, down.position) },
                                )
                            } finally {
                                isZoomGestureActive = false
                            }
                            if (tapped) {
                                val baseScale = defaultScale.coerceIn(0.5f, 1f)
                                val targetScale = if (kotlin.math.abs(canvasScale - baseScale) > 0.001f) {
                                    baseScale
                                } else {
                                    2f
                                }
                                zoomAnimationJob = zoomAnimationScope.launch {
                                    animateHorizontalScaleTo(targetScale, focus = down.position)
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
                        zoomFlingJob?.cancel()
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
                                    zoomAnimationJob?.cancel()
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    if (centroid.x.isFinite() && centroid.y.isFinite() &&
                                        pan.x.isFinite() && pan.y.isFinite() && zoom.isFinite()
                                    ) {
                                        val previousScale = canvasScale
                                        val nextScale = (previousScale * zoom).coerceIn(0.5f, 5.0f)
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
                            zoomFlingJob?.cancel()
                            zoomFlingJob = zoomAnimationScope.launch {
                                val job = kotlin.coroutines.coroutineContext[Job]
                                isCanvasFlinging = true
                                try {
                                    flingCanvas(velocityTracker.calculateVelocity())
                                } finally {
                                    if (zoomFlingJob === job) {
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
                val horizontalLoadingOverlays = remember(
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
                        val anchorX = Snapshot.withoutReadObservation { scrollState.offset }
                        val vWidth = viewportWidthPx
                        val vHeight = viewportHeightPx
                        val verticalOffset = ((vHeight - activeScene.availableHeight) / 2f).coerceAtLeast(0f)
                        // Resolve with leading/trailing margin so pages scrolled into view
                        // mid-flight already carry an anchored overlay that stays glued to
                        // their placeholder rect.
                        val margin = vWidth * LOADING_OVERLAY_MARGIN_VIEWPORTS
                        val viewport = ReaderViewport(
                            bounds = FloatRect.fromLtwh(
                                anchorX - margin,
                                0f,
                                vWidth + margin * 2f,
                                activeScene.availableHeight.toFloat(),
                            ),
                        )
                        val frame = activeScene.resolve(viewport)
                        val items = mutableListOf<AnchoredLoadingOverlay>()
                        for (node in frame.visibleNodes) {
                            if (retainedAssets[node.pageId] == null) {
                                // Fixed to the page, not to its visible slice, so a re-anchor
                                // never moves an overlay and a wide page always shows one.
                                val cy = verticalOffset + (node.sceneBounds.top + node.sceneBounds.bottom) / 2f
                                resolvePlaceholderIndicatorCenters(
                                    pageStart = node.sceneBounds.left - anchorX,
                                    pageExtent = node.sceneBounds.width,
                                    viewportExtent = vWidth,
                                ).forEachIndexed { slot, cx ->
                                    if (cx in -margin..(vWidth + margin)) {
                                        items.add(AnchoredLoadingOverlay(node.pageId, slot, cx, cy))
                                    }
                                }
                            }
                        }
                        AnchoredLoadingOverlays(anchorX, items)
                    }
                }

                ComposeHorizontalSceneRenderer(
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
                    onScrollProgressChanged = { currentX, _ ->
                        updateResourceWindow(activeScene, currentX, currentMotion)
                    },
                    onMotionChanged = { motion ->
                        currentMotion = motion
                        AdaptiveRefreshRateHelper.applyPreference(view, motion)
                        if (motion.isIdle) {
                            updateResourceWindow(activeScene, scrollState.offset, motion)
                        }
                    },
                    onOverScroll = handleOverScroll,
                    onReleaseOverScroll = handleReleaseOverScroll,
                    modifier = Modifier.fillMaxSize().bubbleLookupSurface { area ->
                        val frame = activeScene.resolve(ReaderViewport(FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, activeScene.availableHeight.toFloat())))
                        val dx = -scrollState.offset
                        val dy = ((viewportHeightPx - activeScene.availableHeight) / 2f).coerceAtLeast(0f)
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
                        for ((pageId, slot, centerX, centerY) in horizontalLoadingOverlays.items) {
                            key(pageId, slot) {
                                CenteredOverlay(
                                    centerX = centerX,
                                    centerY = centerY,
                                    modifier = Modifier.loadingOverlayHorizontalAnchor(
                                        horizontalLoadingOverlays.anchorScroll,
                                        scrollState,
                                    ),
                                ) {
                                    val breakPage = pageMap[pageId.value]?.takeIf { it.isChapterBreak }
                                    if (breakPage != null) {
                                        SceneChapterBreakOverlay(breakPage, viewportWidthPx, viewportHeightPx, SCENE_BREAK_STRIP_FRACTION, true)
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
        val isRtl = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
        val prevAlignment = if (isRtl) Alignment.CenterEnd else Alignment.CenterStart
        val nextAlignment = if (isRtl) Alignment.CenterStart else Alignment.CenterEnd
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullState.startDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoPreviousChapter) R.string.pull_to_prev_chapter else R.string.pull_top_no_prev),
            modifier = Modifier.align(prevAlignment),
        )
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullState.endDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoNextChapter) R.string.pull_to_next_chapter else R.string.pull_bottom_no_next),
            modifier = Modifier.align(nextAlignment),
        )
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
