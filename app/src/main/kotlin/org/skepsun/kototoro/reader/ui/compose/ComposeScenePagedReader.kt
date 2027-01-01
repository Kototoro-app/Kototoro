package org.skepsun.kototoro.reader.ui.compose

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewConfiguration
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.generateDecayAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import org.skepsun.kototoro.reader.core.PagedPanBoundsResolver
import org.skepsun.kototoro.reader.core.PagedSceneResourceWindowStrategy
import org.skepsun.kototoro.reader.core.PagedSlot
import org.skepsun.kototoro.reader.ui.pager.ReaderAutoBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.reader.core.SceneResourceWindowRequest
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.core.prefs.ReaderAnimation
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageGeometryHint
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.PageSegment
import org.skepsun.kototoro.reader.core.PagedPageSpec
import org.skepsun.kototoro.reader.core.PagedReaderScene
import org.skepsun.kototoro.reader.core.PagedDragState
import org.skepsun.kototoro.reader.core.PagedMotionSnapshot
import org.skepsun.kototoro.reader.core.PagedSpreadConfig
import org.skepsun.kototoro.reader.core.PagedTransitionResolver
import org.skepsun.kototoro.reader.core.ReaderViewport
import org.skepsun.kototoro.reader.core.SceneReadingDirection
import org.skepsun.kototoro.reader.core.resolveSettledTurnOffset
import org.skepsun.kototoro.reader.core.SpreadBehavior
import org.skepsun.kototoro.reader.core.VisibleNode
import org.skepsun.kototoro.reader.image.KototoroImagePipelineAdapter
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import org.skepsun.kototoro.reader.image.ReaderImageLoadState
import org.skepsun.kototoro.reader.image.ReaderImagePipeline
import org.skepsun.kototoro.reader.image.RendererCapabilities
import org.skepsun.kototoro.reader.render.compose.AnimatedDrawBridge
import org.skepsun.kototoro.reader.render.compose.AnimatedDrawBridgeLifecycle
import org.skepsun.kototoro.reader.render.compose.PageSeamPolicy
import org.skepsun.kototoro.reader.render.compose.SceneImagePresentationCoordinator
import org.skepsun.kototoro.reader.render.compose.ScenePageTransform
import org.skepsun.kototoro.reader.render.compose.ScenePageTransitionRenderer
import org.skepsun.kototoro.reader.render.compose.ScenePageTransition
import org.skepsun.kototoro.reader.render.compose.animatedDrawBridge
import org.skepsun.kototoro.reader.render.compose.drawFrameNodes
import org.skepsun.kototoro.reader.render.compose.rememberComposeScenePrimaryScrollState
import org.skepsun.kototoro.reader.render.compose.resolveScenePageTransition
import org.skepsun.kototoro.reader.render.compose.tileDrawBridge
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import kotlin.math.abs
import kotlin.math.roundToInt

private const val PAGED_PULL_THRESHOLD_FRACTION = 0.18f

/** Quiet period after the camera stops moving before multi-LOD replacement is requested. */
private const val CAMERA_SETTLE_DEBOUNCE_MS = 150L

/**
 * Identity of one camera resting position, used to debounce settle work without keying a
 * [LaunchedEffect] on values that change every frame.
 */
private data class CameraSettleKey(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val scrollOffset: Float,
)

internal fun createInitialPagedPageSpecs(
    pages: List<ReaderPage>,
    adapter: KototoroImagePipelineAdapter? = null,
    defaultRatio: Float = 0.707f,
    breakHint: PageGeometryHint? = null,
): List<PagedPageSpec> {
    return pages.map { page ->
        val pageId = PageId(page.stableKey)
        val cachedDims = adapter?.probeCachedDimensions(pageId)
        val hint = if (page.isChapterBreak && breakHint != null) {
            breakHint
        } else if (cachedDims != null) {
            PageGeometryHint.Exact(cachedDims.width, cachedDims.height)
        } else {
            PageGeometryHint.Estimated(ratio = defaultRatio)
        }
        val segment = when (page.split) {
            ReaderPageSplit.NONE -> PageSegment.FULL
            ReaderPageSplit.LEFT -> PageSegment.LEFT_HALF
            ReaderPageSplit.RIGHT -> PageSegment.RIGHT_HALF
        }
        PagedPageSpec(
            pageId = pageId,
            geometryHint = hint,
            chapterId = page.chapterId,
            chapterPageIndex = page.index,
            segment = segment,
            spreadBehavior = SpreadBehavior.AUTO,
        )
    }
}

/**
 * Modern Paged Scene Reader Composable driven by the decoupled Reader Scene Engine (ADR 0002 Phase 3C).
 *
 * Unifies Single-Page (LTR, RTL Manga, Vertical Paged) and Double-Page Spreads:
 * - Mathematical slot resolution via [PagedReaderScene] with zero Compose layout overhead.
 * - Draw-phase rendering via [drawFrameNodes], bypassing Composition and Layout on drag & snap.
 * - [PagedDragState] for content-pan handoff and velocity- and threshold-aware slot snapping.
 * - Full resource windowing via [KototoroImagePipelineAdapter] (slot-scoped lookahead & eviction).
 * - High-precision pinch-to-zoom (1x..5x) and single-slot pan.
 * - Pull gestures for previous/next chapter boundaries.
 */
@Composable
fun ComposeScenePagedReader(
    pages: List<ReaderPage>,
    initialPage: Int,
    isDoublePage: Boolean = false,
    coverPage: Boolean = false,
    readingDirection: SceneReadingDirection = SceneReadingDirection.LEFT_TO_RIGHT,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    onPagesChanged: (lowerKey: Long, upperKey: Long, activeKey: Long) -> Unit,
    requestedPage: Int? = null,
    requestedPageSmooth: Boolean = false,
    onPageRequestInterrupted: () -> Unit = {},
    onRegisterPanTurnHandler: ((Int) -> Boolean) -> (() -> Unit) = { {} },
    panBeforePageTurnEnabled: Boolean = true,
    zoomCommand: ComposeReaderZoomCommand? = null,
    isZoomEnabled: Boolean = true,
    defaultScale: Float = 1f,
    isPullGestureEnabled: Boolean = false,
    canGoPreviousChapter: Boolean = true,
    canGoNextChapter: Boolean = true,
    onPullChapter: (delta: Int) -> Unit = {},
    onShowErrorDetails: (Throwable, String?) -> Unit = { _, _ -> },
    onRetryError: (Throwable, retry: () -> Unit) -> Unit = { _, retry -> retry() },
    resolveErrorStringId: (Throwable) -> Int = ExceptionResolver::getResolveStringId,
    isAnimationEnabled: Boolean = true,
    pageAnimation: ReaderAnimation = ReaderAnimation.DEFAULT,
    readerBackground: ReaderBackground = ReaderBackground.BLACK,
    readerBackgroundColor: Int = android.graphics.Color.BLACK,
    bookBackgroundTint: Int? = null,
    zoomMode: ZoomMode = ZoomMode.FIT_CENTER,
    isReaderOptimizationEnabled: Boolean = false,
    isPreloadReductionEnabled: Boolean = false,
    isCropEnabled: Boolean = false,
    bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    imageColorFilter: ColorFilter? = null,
    scalingConfig: org.skepsun.kototoro.reader.image.ReaderScalingConfig =
        org.skepsun.kototoro.reader.image.ReaderScalingConfig.Default,
    pageOverlay: @Composable BoxScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (pages.isEmpty()) return

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val metricsStore = LocalReaderPageMetricsStore.current

    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }

    val pageMap = remember(pages) { pages.associateBy { it.stableKey } }
    val currentPageMap = rememberUpdatedState(pageMap)
    val pageLookup: (PageId) -> ReaderPage? = remember {
        { id -> currentPageMap.value[id.value]?.takeUnless { it.isChapterBreak } }
    }
    // The scene keys pages by their stable identity; everything outside of it uses the key of the current load.
    val readerKeyOf: (PageId) -> Long = remember {
        { id -> currentPageMap.value[id.value]?.readerKey ?: id.value }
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

    val scaledCache = remember(scalingConfig) {
        if (scalingConfig.isDefault) null else org.skepsun.kototoro.reader.image.ReaderScaledBitmapCache(coroutineScope)
    }
    DisposableEffect(scaledCache) {
        onDispose { scaledCache?.clear() }
    }
    val scaledCacheRevisionState = scaledCache?.revision?.collectAsState()

    DisposableEffect(adapter) {
        onDispose { adapter.close() }
    }

    val scene = remember(viewportWidthPx, viewportHeightPx, isDoublePage, coverPage, readingDirection, zoomMode) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) null
        else {
            PagedReaderScene(
                viewportWidth = viewportWidthPx.toInt(),
                viewportHeight = viewportHeightPx.toInt(),
                config = PagedSpreadConfig(
                    isDoublePage = isDoublePage,
                    isCoverOffset = coverPage,
                    readingDirection = readingDirection,
                    pageSpacingPx = 0,
                    zoomMode = zoomMode,
                ),
                initialSpecs = createInitialPagedPageSpecs(
                    pages,
                    adapter,
                    breakHint = sceneChapterBreakHint(viewportWidthPx, viewportHeightPx),
                ),
            )
        }
    }

    val animatedBridge = remember { AnimatedDrawBridge(autoUpdateVisiblePages = false) }
    AnimatedDrawBridgeLifecycle(animatedBridge)

    val shouldAnimate = isAnimationEnabled && pageAnimation != ReaderAnimation.NONE

    val primaryExtent = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
    val initialPosition = remember(pages, initialPage) { initialPage.coerceIn(pages.indices) }

    val scrollState = rememberComposeScenePrimaryScrollState(
        initialOffset = 0f,
        maxOffset = Float.MAX_VALUE,
        // Scale modes rebuild placements, but do not change slot navigation coordinates.
        key = remember(viewportWidthPx, viewportHeightPx, isDoublePage, coverPage, readingDirection) { Any() },
    )
    /**
     * Viewport rectangle the scroll position was last anchored to, i.e. the size the anchored slot
     * was computed against. The scene and the scroll state are both rebuilt from the viewport size,
     * so a resize leaves a fresh scene at offset zero: this records the geometry the anchor belongs
     * to and lets the resize path re-anchor instead of falling back to page one. A zero extent means
     * "never anchored yet" and keeps the launch behaviour.
     */
    var anchoredViewportWidthPx by remember { mutableFloatStateOf(0f) }
    var anchoredViewportHeightPx by remember { mutableFloatStateOf(0f) }

    /** Slot the reading position is anchored to; -1 until the reader has anchored once. */
    var lastAnchoredSlot by remember { mutableIntStateOf(-1) }

    /**
     * Bumped when the fit changes under an unchanged viewport, so the anchoring effect re-derives
     * the anchored slot against the new geometry. It is deliberately not `sceneRevision`: that value
     * is a draw dependency and over-bumping it would invalidate drawing for no reason.
     */
    var anchorTrigger by remember { mutableIntStateOf(0) }
    var sceneRevision by remember { mutableLongStateOf(0L) }
    val retainedAssets by adapter.assets.collectAsStateWithLifecycle()

    // Resource needs flow through the planner seam (improvement plan §8.1): the host no
    // longer hand-rolls the prefetch request list. Lookahead narrows when the user enabled
    // preload reduction (battery/data saver).
    val transitionStyle = remember(pageAnimation) { resolveScenePageTransition(pageAnimation) }
    val resourceWindowPlanner = remember(isPreloadReductionEnabled, transitionStyle) {
        PagedSceneResourceWindowStrategy(
            lookaheadSlots = if (isPreloadReductionEnabled) 1 else 2,
            // A tap can replace the entire viewport before a cached source can be decoded.
            // Keep just the two neighbours drawable. Cover also needs them with reduced preload.
            prepareAdjacentSlots = !isPreloadReductionEnabled || transitionStyle == ScenePageTransition.COVER,
        )
    }
    // Gesture and decode callbacks outlive recomposition when the animation preference or scaling adapter changes.
    val currentResourceWindowPlanner = rememberUpdatedState(resourceWindowPlanner)
    val currentAdapter = rememberUpdatedState(adapter)

    val pageCurlState = rememberComposeReaderPageCurlState()
    // The renderer reports the limits it will actually draw within, once, from the canvas it draws
    // into: the decode planner's policy ceiling is an upper bound, not a per-device measurement.
    var rendererCapabilitiesReported by remember(adapter) { mutableStateOf(false) }
    // Slot the in-flight page transition is anchored on: the slot the current drag started from,
    // or the nearest slot while idle. Cover keeps this page in place; curl folds it away.
    var transitionAnchorSlot by remember { mutableIntStateOf(initialPosition) }

    val autoBgColors = remember { mutableStateMapOf<PageId, Int>() }
    LaunchedEffect(retainedAssets, readerBackground) {
        if (readerBackground != ReaderBackground.AUTO) return@LaunchedEffect
        for ((pageId, asset) in retainedAssets) {
            if (!autoBgColors.containsKey(pageId)) {
                val bmp = when (asset) {
                    is ReaderImageAsset.ComposeImage -> asset.imageBitmap.asAndroidBitmap()
                    is ReaderImageAsset.AndroidBitmap -> asset.bitmap
                    is ReaderImageAsset.Tiled -> asset.overviewKey?.let { asset.tileStore.tile(it)?.payload as? Bitmap }
                    is ReaderImageAsset.Preview -> asset.imageBitmap.asAndroidBitmap()
                    else -> null
                }
                if (bmp != null) {
                    val resolved = withContext(Dispatchers.Default) {
                        ReaderAutoBackground.resolve(bmp)
                    }
                    autoBgColors[pageId] = resolved
                }
            }
        }
    }

    fun resolveSlotBackgroundColor(slot: PagedSlot): Int {
        if (readerBackground != ReaderBackground.AUTO) {
            return resolveScenePagedBackground(readerBackground, readerBackgroundColor, null, bookBackgroundTint)
        }
        val placements = slot.placements
        if (placements.isEmpty()) {
            return resolveScenePagedBackground(readerBackground, readerBackgroundColor, null, bookBackgroundTint)
        }
        val firstAuto = autoBgColors[placements.first().pageId]
        val secondAuto = placements.getOrNull(1)?.let { autoBgColors[it.pageId] }
        val mergedAuto = resolveDoublePageBackground(
            background = readerBackground,
            configuredColor = readerBackgroundColor,
            firstAutoColor = firstAuto,
            secondAutoColor = secondAuto,
        ).takeIf { firstAuto != null || secondAuto != null }
        return resolveScenePagedBackground(readerBackground, readerBackgroundColor, mergedAuto, bookBackgroundTint)
    }

    val fallbackBackgroundColor = remember(readerBackground, readerBackgroundColor, bookBackgroundTint) {
        resolveScenePagedBackground(readerBackground, readerBackgroundColor, null, bookBackgroundTint)
    }

    var lastReportedPages by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    var statusPageId by remember { mutableStateOf(PageId(pages[initialPosition].stableKey)) }

    var pullStartDistancePx by remember { mutableFloatStateOf(0f) }
    var pullEndDistancePx by remember { mutableFloatStateOf(0f) }
    val pullThresholdPx = primaryExtent * PAGED_PULL_THRESHOLD_FRACTION

    var canvasScale by remember(defaultScale) { mutableFloatStateOf(defaultScale.coerceIn(1f, 5f)) }
    var canvasOffsetX by remember { mutableFloatStateOf(0f) }
    var canvasOffsetY by remember { mutableFloatStateOf(0f) }
    var zoomedSlotIndex by remember { mutableIntStateOf(0) }

    var snapAnimationJob by remember { mutableStateOf<Job?>(null) }
    var zoomAnimationJob by remember { mutableStateOf<Job?>(null) }
    var isZoomGestureActive by remember { mutableStateOf(false) }
    var isZoomAnimating by remember { mutableStateOf(false) }
    var isCanvasPanning by remember { mutableStateOf(false) }
    var isCanvasFlinging by remember { mutableStateOf(false) }
    var isCanvasAnimating by remember { mutableStateOf(false) }
    var canvasFlingJob by remember { mutableStateOf<Job?>(null) }
    var panAnimationJob by remember { mutableStateOf<Job?>(null) }
    var panTargetOffset by remember { mutableStateOf<Offset?>(null) }
    // Pointer input is a long-lived coroutine. Keep the jobs behind updated state holders so a
    // gesture that starts after recomposition sees the current animation, not a stale captured job.
    val currentOnPageRequestInterrupted by rememberUpdatedState(onPageRequestInterrupted)
    val currentOnRegisterPanTurnHandler = rememberUpdatedState(onRegisterPanTurnHandler)
    val currentPanBeforePageTurnEnabled = rememberUpdatedState(panBeforePageTurnEnabled)
    val currentSnapAnimationJob = rememberUpdatedState(snapAnimationJob)
    val currentZoomAnimationJob = rememberUpdatedState(zoomAnimationJob)
    val flingDecay = remember {
        FloatExponentialDecaySpec(
            frictionMultiplier = PAGED_CANVAS_FLING_FRICTION,
            absVelocityThreshold = PAGED_CANVAS_FLING_STOP_VELOCITY_PX_PER_SEC,
        ).generateDecayAnimationSpec<Float>()
    }

    fun getSlotContentBounds(slotIndex: Int): FloatRect? {
        val currentScene = scene ?: return null
        val slot = currentScene.allSlots.getOrNull(slotIndex) ?: return null
        val placements = slot.placements
        if (placements.isEmpty()) return null
        return FloatRect(
            left = placements.minOf { it.boundsInSlot.left },
            top = placements.minOf { it.boundsInSlot.top },
            right = placements.maxOf { it.boundsInSlot.right },
            bottom = placements.maxOf { it.boundsInSlot.bottom },
        )
    }

    fun getSlotPanRanges(slotIndex: Int, scale: Float): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>> {
        val bounds = getSlotContentBounds(slotIndex)
        val contentLeft = bounds?.left ?: 0f
        val contentRight = bounds?.right ?: viewportWidthPx
        val contentTop = bounds?.top ?: 0f
        val contentBottom = bounds?.bottom ?: viewportHeightPx

        val panX = PagedPanBoundsResolver.resolvePanRange(
            contentMin = contentLeft,
            contentMax = contentRight,
            viewportSize = viewportWidthPx,
            scale = scale,
        )
        val panY = PagedPanBoundsResolver.resolvePanRange(
            contentMin = contentTop,
            contentMax = contentBottom,
            viewportSize = viewportHeightPx,
            scale = scale,
        )
        return panX to panY
    }

    /**
     * Whether single-pointer dragging at the current transform is owned by the content canvas
     * instead of page navigation — i.e. the content is enlarged and has room to pan.
     *
     * Mirrors the legacy reader where enlarged content pans with inertia on release: the canvas
     * owns the drag whenever there is pan room in any direction — from user zoom (scale > 1) or
     * from the layout itself overflowing the viewport at baseline scale (FIT_HEIGHT / FIT_WIDTH
     * widen or heighten content past the screen, native-size KEEP_START surpasses it). Fitting
     * pages resolve degenerate ranges and keep plain swipe-to-flip with no canvas inertia.
     */
    fun isSlotPannable(slotIndex: Int, scale: Float): Boolean {
        if (scale > 1f) return true
        val (panX, panY) = getSlotPanRanges(slotIndex, scale)
        return panX.endInclusive > panX.start + 0.5f || panY.endInclusive > panY.start + 0.5f
    }

    fun resolveSlotInitialOffsets(slotIndex: Int): Pair<Float, Float> {
        val bounds = getSlotContentBounds(slotIndex) ?: return 0f to 0f
        val isRtl = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
        val initX = PagedPanBoundsResolver.resolveInitialOverflowOffset(
            contentMin = bounds.left,
            contentMax = bounds.right,
            viewportSize = viewportWidthPx,
            scale = 1f,
            isStartReversed = isRtl,
        )
        val initY = PagedPanBoundsResolver.resolveInitialOverflowOffset(
            contentMin = bounds.top,
            contentMax = bounds.bottom,
            viewportSize = viewportHeightPx,
            scale = 1f,
            isStartReversed = false,
        )
        return initX to initY
    }

    val slotZoomMap = remember(zoomMode) { HashMap<PageId, PagedSlotZoom>() }

    var appliedZoomMode by remember { mutableStateOf(zoomMode) }
    LaunchedEffect(zoomMode, scene) {
        if (scene == null || appliedZoomMode == zoomMode) return@LaunchedEffect
        snapAnimationJob?.cancel()
        zoomAnimationJob?.cancel()
        canvasFlingJob?.cancel()
        panAnimationJob?.cancel()
        panTargetOffset = null
        val currentSlot = (scrollState.offset / primaryExtent.coerceAtLeast(1f)).roundToInt()
            .coerceIn(0, (scene.slotCount - 1).coerceAtLeast(0))
        canvasScale = 1f
        val (initialX, initialY) = resolveSlotInitialOffsets(currentSlot)
        canvasOffsetX = initialX
        canvasOffsetY = initialY
        zoomedSlotIndex = currentSlot
        transitionAnchorSlot = currentSlot
        scrollState.snapTo(currentSlot * primaryExtent)
        scrollState.isDragging = false
        scrollState.isFlinging = false
        pullStartDistancePx = 0f
        pullEndDistancePx = 0f
        // The fit changed under an unchanged viewport, so re-run the anchoring effect: it re-derives
        // the same slot against the new geometry instead of trusting the offsets from the old one.
        anchorTrigger++
        appliedZoomMode = zoomMode
    }

    fun saveSlotZoom(slotIndex: Int, scale: Float, offsetX: Float, offsetY: Float) {
        val currentScene = scene ?: return
        val key = currentScene.allSlots.getOrNull(slotIndex)?.progressAnchorPageId ?: return
        slotZoomMap[key] = PagedSlotZoom(scale, offsetX, offsetY)
    }

    fun getSlotZoom(slotIndex: Int): PagedSlotZoom? {
        val currentScene = scene ?: return null
        val key = currentScene.allSlots.getOrNull(slotIndex)?.progressAnchorPageId ?: return null
        return slotZoomMap[key]
    }

    fun resolveSlotTransform(slotIndex: Int): PagedSlotZoom {
        if (slotIndex == zoomedSlotIndex) return PagedSlotZoom(canvasScale, canvasOffsetX, canvasOffsetY)
        val saved = getSlotZoom(slotIndex)
        if (saved != null) {
            val (panX, panY) = getSlotPanRanges(slotIndex, saved.scale)
            return saved.copy(offsetX = saved.offsetX.coerceIn(panX), offsetY = saved.offsetY.coerceIn(panY))
        }
        val (initialX, initialY) = resolveSlotInitialOffsets(slotIndex)
        return PagedSlotZoom(1f, initialX, initialY)
    }

    fun updateResourceWindow(
        currentScene: PagedReaderScene,
        currentOffset: Float,
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
        val pe = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
        if (pe <= 0f) return

        val vp = if (readingDirection.isHorizontal) {
            ReaderViewport(FloatRect.fromLtwh(currentOffset, 0f, viewportWidthPx, viewportHeightPx))
        } else {
            ReaderViewport(FloatRect.fromLtwh(0f, currentOffset, viewportWidthPx, viewportHeightPx))
        }
        val frame = currentScene.resolve(vp)
        val progress = frame.progress
        val activeId = progress.activePageId
        if (activeId != null) {
            statusPageId = activeId
        }

        val coverPinnedSlot = if (transitionStyle == ScenePageTransition.COVER) {
            sceneCoverPinnedSlot(transitionAnchorSlot, currentOffset, pe)
        } else {
            null
        }

        // Request intersecting lattice tiles for visible tiled pages.
        // The screen viewport is the bound: a neighbour slot rendered at scale 1 would otherwise
        // report its whole page as visible and pin a page of level-zero tiles.
        val contentNodes = currentScene.slotsIntersecting(vp.bounds)
            .flatMap { slot ->
                val transform = resolveSlotTransform(slot.slotIndex)
                slot.screenVisibleContentNodes(
                    screenViewportBounds = vp.bounds,
                    scale = transform.scale,
                    offsetX = transform.offsetX,
                    offsetY = transform.offsetY,
                    isPinnedToViewport = slot.slotIndex == coverPinnedSlot,
                    isRightToLeft = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT,
                )
            }
        val visibleFrame = frame.copy(visibleNodes = contentNodes)
        val activeAdapter = currentAdapter.value
        currentResourceWindowPlanner.value.plan(
            SceneResourceWindowRequest(
                scene = currentScene,
                frame = visibleFrame,
                pinnedSlotIndex = coverPinnedSlot,
            ),
        )?.let { activeAdapter.updateResourceWindow(it) }
        SceneImagePresentationCoordinator.coordinateVisibleTiles(visibleFrame, activeAdapter)
    }

    LaunchedEffect(adapter, scrollState.offset, scene, retainedAssets, resourceWindowPlanner) {
        if (scene != null) {
            updateResourceWindow(scene, scrollState.offset)
        }
    }

    // Settle-only page reporting: prevents mid-gesture chapter reload collisions
    LaunchedEffect(lastAnchoredSlot, scene) {
        val currentScene = scene ?: return@LaunchedEffect
        if (lastAnchoredSlot < 0) return@LaunchedEffect
        snapshotFlow {
            val isIdle = !scrollState.isDragging && !scrollState.isFlinging
            if (isIdle) Triple(scrollState.offset, sceneRevision, currentPageMap.value) else null
        }
            .filterNotNull()
            .mapNotNull { (offset, _, _) ->
                if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return@mapNotNull null
                val vp = if (readingDirection.isHorizontal) {
                    ReaderViewport(FloatRect.fromLtwh(offset, 0f, viewportWidthPx, viewportHeightPx))
                } else {
                    ReaderViewport(FloatRect.fromLtwh(0f, offset, viewportWidthPx, viewportHeightPx))
                }
                val progress = currentScene.resolve(vp).progress
                val lowerId = progress.lowerPageId ?: return@mapNotNull null
                val upperId = progress.upperPageId ?: return@mapNotNull null
                val activeId = progress.activePageId ?: return@mapNotNull null
                Triple(readerKeyOf(lowerId), readerKeyOf(upperId), readerKeyOf(activeId))
            }
            .distinctUntilChanged()
            .collect { (lowerKey, upperKey, activeKey) ->
                lastReportedPages = Triple(lowerKey, upperKey, activeKey)
                onPagesChanged(lowerKey, upperKey, activeKey)
                // The settled window also drives the viewport's accessibility description, and that
                // write only reaches the accessibility tree on a later frame. A settled reader is
                // idle and produces none, so the announcement kept the previous page until unrelated
                // input arrived (defect verified on device, finding 1 / ESR tsk_8ea8dffe). Waiting for
                // one frame publishes it without rebuilding or re-measuring anything.
                withFrameNanos { }
            }
    }

    // 150ms Zoom settle signal to trigger multi-LOD progressive replacement.
    // The camera is a snapshotFlow with a real debounce rather than effect keys, because keying on
    // a scroll offset restarts (cancels and relaunches) the coroutine on every frame of a turn,
    // which is pure overhead next to the settle work this exists to perform.
    LaunchedEffect(adapter, scene, sceneRevision) {
        if (scene == null) return@LaunchedEffect
        snapshotFlow { CameraSettleKey(canvasScale, canvasOffsetX, canvasOffsetY, scrollState.offset) }
            .debounce(CAMERA_SETTLE_DEBOUNCE_MS)
            .collect {
                if (viewportWidthPx <= 0f || viewportHeightPx <= 0f) return@collect
                val slot = scene.allSlots.getOrNull(zoomedSlotIndex) ?: return@collect
                val visibleBounds = slot.contentViewport(canvasScale, canvasOffsetX, canvasOffsetY)
                // Decode LOD is relative to fit-to-screen, whereas canvasScale is relative
                // to the selected layout. Native-size and fill modes can already exceed fit.
                val layoutScale = slot.placements.maxOfOrNull {
                    maxOf(it.boundsInSlot.width / viewportWidthPx, it.boundsInSlot.height / viewportHeightPx)
                } ?: 1f
                adapter.onCameraSettled(
                    SceneImagePresentationCoordinator.createCameraSnapshot(canvasScale * layoutScale, visibleBounds),
                    scene = scene,
                    activePageIds = slot.pageIds,
                )
                val frame = scene.resolve(ReaderViewport(slot.bounds))
                // Bound the request by the camera's visible region, not by the slot's own viewport.
                SceneImagePresentationCoordinator.coordinateVisibleTiles(
                    frame.copy(
                        visibleNodes = slot.screenVisibleContentNodes(
                            screenViewportBounds = visibleBounds,
                            scale = canvasScale,
                            offsetX = canvasOffsetX,
                            offsetY = canvasOffsetY,
                        ),
                    ),
                    adapter,
                )
            }
    }

    // Zero-CLS anchor compensation on image decode
    DisposableEffect(adapter, scene) {
        if (scene != null) {
            adapter.onAssetLoaded = { pageId, asset ->
                val exactSize = when (asset) {
                    is ReaderImageAsset.ComposeImage -> IntSize(asset.imageBitmap.width, asset.imageBitmap.height)
                    is ReaderImageAsset.AndroidBitmap -> IntSize(asset.bitmap.width, asset.bitmap.height)
                    is ReaderImageAsset.Animated -> IntSize(asset.width, asset.height)
                    is ReaderImageAsset.Tiled -> asset.grid.pageSize
                    else -> null
                }
                if (exactSize != null) {
                    val vp = if (readingDirection.isHorizontal) {
                        ReaderViewport(FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, viewportHeightPx))
                    } else {
                        ReaderViewport(FloatRect.fromLtwh(0f, scrollState.offset, viewportWidthPx, viewportHeightPx))
                    }
                    val compensation = scene.updatePageHint(
                        pageId = pageId,
                        newHint = PageGeometryHint.Exact(exactSize.width, exactSize.height),
                        currentViewport = vp,
                    )
                    sceneRevision = scene.revision
                    if (viewportWidthPx > 0f && viewportHeightPx > 0f) {
                        val pe = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
                        scrollState.maxOffset = ((scene.slotCount - 1) * pe).coerceAtLeast(0f)
                    }
                    if (compensation != null) {
                        val delta = if (readingDirection.isHorizontal) compensation.deltaX else compensation.deltaY
                        if (delta != 0f) {
                            scrollState.snapBy(delta)
                        }
                    }
                    updateResourceWindow(scene, scrollState.offset)
                }
            }
        }
        onDispose {
            adapter.onAssetLoaded = null
        }
    }

    // Initial positioning and re-anchoring after a viewport change. Keyed on the scroll offset so
    // the recorded anchor follows turns, drags, flings and programmatic jumps, not only the two
    // moments that happen to rebuild the scene.
    LaunchedEffect(scene, sceneRevision, anchorTrigger, scrollState.offset, viewportWidthPx, viewportHeightPx) {
        val currentScene = scene
        if (currentScene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
            val pe = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
            if (pe <= 0f) return@LaunchedEffect
            val geometryChanged = anchoredViewportWidthPx != viewportWidthPx ||
                anchoredViewportHeightPx != viewportHeightPx
            val isFirstAnchor = anchoredViewportWidthPx <= 0f || anchoredViewportHeightPx <= 0f
            if (!geometryChanged && !isFirstAnchor) {
                // Not a resize: the reader has to keep following the reading position, whether it
                // moved by a turn, a drag, a fling or a programmatic jump. The scroll state carries
                // the committed slot whether or not it is currently animating.
                val travelledSlot = (scrollState.offset / pe).roundToInt()
                if (lastAnchoredSlot != travelledSlot) {
                    lastAnchoredSlot = travelledSlot
                }
                return@LaunchedEffect
            }
            // A resize keeps the anchored slot and only re-resolves its geometry against the new
            // viewport. The first anchor has no slot yet and comes from the launch page.
            val targetSlot = if (isFirstAnchor) {
                val targetPage = pages.getOrNull(initialPage.coerceIn(pages.indices))
                if (targetPage != null) {
                    currentScene.slotIndexOf(PageId(targetPage.stableKey)).coerceAtLeast(0)
                } else {
                    0
                }
            } else {
                lastAnchoredSlot.coerceIn(0, (currentScene.slotCount - 1).coerceAtLeast(0))
            }
            scrollState.maxOffset = ((currentScene.slotCount - 1) * pe).coerceAtLeast(0f)
            scrollState.snapTo((targetSlot * pe).coerceIn(0f, scrollState.maxOffset))
            val savedZoom = getSlotZoom(targetSlot)
            if (savedZoom != null) {
                val (panX, panY) = getSlotPanRanges(targetSlot, savedZoom.scale)
                canvasScale = savedZoom.scale
                canvasOffsetX = savedZoom.offsetX.coerceIn(panX)
                canvasOffsetY = savedZoom.offsetY.coerceIn(panY)
            } else {
                val (initX, initY) = resolveSlotInitialOffsets(targetSlot)
                canvasScale = 1f
                canvasOffsetX = initX
                canvasOffsetY = initY
            }
            zoomedSlotIndex = targetSlot
            transitionAnchorSlot = targetSlot
            sceneRevision = currentScene.revision
            lastAnchoredSlot = targetSlot
            anchoredViewportWidthPx = viewportWidthPx
            anchoredViewportHeightPx = viewportHeightPx
            updateResourceWindow(currentScene, scrollState.offset)
        }
    }

    // Page updates. The update window is measured against the scene the anchor belongs to; after a
    // resize the anchoring effect above runs first and this must not snap back to the launch page.
    // Keyed on the anchor too: a window expansion landing before the first anchor must replay.
    val isAnchored by remember {
        derivedStateOf {
            lastAnchoredSlot >= 0 &&
                anchoredViewportWidthPx == viewportWidthPx &&
                anchoredViewportHeightPx == viewportHeightPx
        }
    }
    LaunchedEffect(pages, scene, isAnchored) {
        val currentScene = scene
        if (currentScene != null && isAnchored) {
            val pe = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
            val currentVp = if (readingDirection.isHorizontal) {
                ReaderViewport(FloatRect.fromLtwh(scrollState.offset, 0f, viewportWidthPx, viewportHeightPx))
            } else {
                ReaderViewport(FloatRect.fromLtwh(0f, scrollState.offset, viewportWidthPx, viewportHeightPx))
            }
            val newSpecs = createInitialPagedPageSpecs(
                pages,
                adapter,
                breakHint = sceneChapterBreakHint(viewportWidthPx, viewportHeightPx),
            )
            val compensation = currentScene.updatePagedPages(newSpecs, currentVp)
            sceneRevision = currentScene.revision
            if (pe > 0f) {
                scrollState.maxOffset = ((currentScene.slotCount - 1) * pe).coerceAtLeast(0f)
            }
            if (compensation != null) {
                val delta = if (readingDirection.isHorizontal) compensation.deltaX else compensation.deltaY
                if (delta != 0f) {
                    scrollState.snapBy(delta)
                }
            } else if (initialPosition in pages.indices) {
                val targetPage = pages[initialPosition]
                val targetSlot = currentScene.slotIndexOf(PageId(targetPage.stableKey))
                if (targetSlot >= 0 && pe > 0f) {
                    val targetOffset = (targetSlot * pe).coerceIn(0f, scrollState.maxOffset)
                    scrollState.snapTo(targetOffset)
                }
            }
            updateResourceWindow(currentScene, scrollState.offset)
            adapter.reloadChangedPages()
        }
    }

    // Observation-gated resolution reporting: installed ONLY while the options/display sheet is
    // open, keeping per-frame work, effect restarts, and allocations strictly zero while reading.
    val metricsObserved = metricsStore?.isObserved?.collectAsState()?.value == true
    if (metricsObserved && metricsStore != null) {
        LaunchedEffect(
            metricsStore,
            scene,
            sceneRevision,
            statusPageId,
            canvasScale,
            zoomedSlotIndex,
            retainedAssets,
            isCropEnabled,
            viewportWidthPx,
            viewportHeightPx,
        ) {
            val currentScene = scene ?: return@LaunchedEffect
            val pe = if (readingDirection.isHorizontal) viewportWidthPx else viewportHeightPx
            if (pe <= 0f) return@LaunchedEffect
            val settledSlotIdx = statusPageId?.let { id ->
                currentScene.slotIndexOf(id).takeIf { it >= 0 }
            } ?: (scrollState.offset / pe).roundToInt().coerceIn(0, (currentScene.slotCount - 1).coerceAtLeast(0))
            val slot = currentScene.allSlots.getOrNull(settledSlotIdx) ?: return@LaunchedEffect
            val slotScale = resolveSlotTransform(settledSlotIdx).scale
            // Placements follow reading order, so an RTL spread lists its right page first; label by
            // where each page is actually drawn.
            val pageSlots = resolveSpreadPageSlots(slot.placements.map { it.boundsInSlot.left })
            slot.placements.forEachIndexed { placementIdx, placement ->
                val pageObj = currentPageMap.value[placement.pageId.value]
                if (pageObj != null && !pageObj.isChapterBreak) {
                    val asset = retainedAssets[placement.pageId]
                    val decodedSize = extractSceneDecodedSize(asset)
                    val regionDims = when (asset) {
                        is ReaderImageAsset.Tiled -> asset.grid.pageSize
                        else -> null
                    }
                    // Tiled regions are measured in the decoded image (the SR output when enhanced); keep its full
                    // oriented size so the store can project the region back into original pixel space.
                    val regionSourceSize = (asset as? ReaderImageAsset.Tiled)?.grid?.geometry?.orientedSize()
                    val isSplit = pageObj.split != ReaderPageSplit.NONE
                    val displayedW = (placement.boundsInSlot.width * slotScale).roundToInt().coerceAtLeast(1)
                    val displayedH = (placement.boundsInSlot.height * slotScale).roundToInt().coerceAtLeast(1)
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
                            pageSlot = pageSlots.getOrNull(placementIdx),
                            decodedWidthPx = decodedSize?.width,
                            decodedHeightPx = decodedSize?.height,
                            rendererName = if (asset is ReaderImageAsset.Tiled) {
                                "ScenePagedTiled"
                            } else {
                                "ScenePaged"
                            },
                        ),
                    )
                }
            }
        }
    }

    /**
     * The single programmatic navigation entry: snaps (or animates) to [targetSlot] and
     * restores the target slot's saved zoom on arrival. Shared by the `requestedPage` prop
     * effect and the viewport's accessibility actions (improvement plan §5.2: reuse the
     * existing navigation entry, no parallel accessibility-only page-turn logic).
     */
    fun navigateToSlot(targetSlot: Int, smooth: Boolean) {
        val currentScene = scene ?: return
        if (primaryExtent <= 0f || targetSlot < 0 || targetSlot >= currentScene.slotCount) return
        val targetOffset = (targetSlot * primaryExtent).coerceIn(0f, scrollState.maxOffset)
        snapAnimationJob?.cancel()
        panAnimationJob?.cancel()
        panTargetOffset = null
        transitionAnchorSlot = (scrollState.offset / primaryExtent).roundToInt()
        saveSlotZoom(zoomedSlotIndex, canvasScale, canvasOffsetX, canvasOffsetY)
        val updateToTargetSlot = {
            val saved = getSlotZoom(targetSlot)
            if (saved != null) {
                val (panX, panY) = getSlotPanRanges(targetSlot, saved.scale)
                canvasScale = saved.scale
                canvasOffsetX = saved.offsetX.coerceIn(panX)
                canvasOffsetY = saved.offsetY.coerceIn(panY)
            } else {
                val (initX, initY) = resolveSlotInitialOffsets(targetSlot)
                canvasScale = 1f
                canvasOffsetX = initX
                canvasOffsetY = initY
            }
            zoomedSlotIndex = targetSlot
            transitionAnchorSlot = targetSlot
        }
        if (smooth && shouldAnimate) {
            snapAnimationJob = coroutineScope.launch {
                scrollState.isFlinging = true
                try {
                    animate(
                        initialValue = scrollState.offset,
                        targetValue = targetOffset,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    ) { value, _ ->
                        scrollState.snapTo(value)
                        updateResourceWindow(currentScene, value)
                    }
                    updateToTargetSlot()
                } finally {
                    scrollState.isFlinging = false
                }
            }
        } else {
            scrollState.snapTo(targetOffset)
            updateResourceWindow(currentScene, targetOffset)
            updateToTargetSlot()
        }
    }

    /**
     * Attempts to pan an overflowing page toward its end (forward) or beginning (backward) before
     * turning to the adjacent page. Returns true if the page-turn action was consumed by a pan.
     */
    fun tryPanBeforePageTurn(
        delta: Int,
        currentScene: PagedReaderScene? = scene,
        pe: Float = primaryExtent,
    ): Boolean {
        if (currentScene == null || delta == 0 || pe <= 0f || viewportWidthPx <= 0f || viewportHeightPx <= 0f || currentScene.slotCount <= 0) {
            return false
        }
        if (snapAnimationJob?.isActive == true || scrollState.isDragging || scrollState.isFlinging) {
            return false
        }
        val currentSlot = (scrollState.offset / pe).roundToInt().coerceIn(0, currentScene.slotCount - 1)
        if (zoomedSlotIndex != currentSlot) {
            val saved = getSlotZoom(currentSlot)
            if (saved != null) {
                val (panX, panY) = getSlotPanRanges(currentSlot, saved.scale)
                canvasScale = saved.scale
                canvasOffsetX = saved.offsetX.coerceIn(panX)
                canvasOffsetY = saved.offsetY.coerceIn(panY)
            } else {
                val (initX, initY) = resolveSlotInitialOffsets(currentSlot)
                canvasScale = 1f
                canvasOffsetX = initX
                canvasOffsetY = initY
            }
            zoomedSlotIndex = currentSlot
        }
        val (panRangeX, panRangeY) = getSlotPanRanges(currentSlot, canvasScale)
        val base = panTargetOffset ?: Offset(canvasOffsetX, canvasOffsetY)
        val step = org.skepsun.kototoro.reader.core.PagedPanStepResolver.resolveNextPanStep(
            delta = delta,
            readingDirection = readingDirection,
            currentOffsetX = base.x,
            currentOffsetY = base.y,
            panRangeX = panRangeX,
            panRangeY = panRangeY,
            viewportWidth = viewportWidthPx,
            viewportHeight = viewportHeightPx,
        ) ?: return false

        canvasFlingJob?.cancel()
        panAnimationJob?.cancel()
        val target = Offset(step.offsetX, step.offsetY)
        if (shouldAnimate) {
            panTargetOffset = target
            val startX = canvasOffsetX
            val startY = canvasOffsetY
            panAnimationJob = coroutineScope.launch {
                val job = currentCoroutineContext().job
                isCanvasAnimating = true
                try {
                    animate(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    ) { fraction, _ ->
                        canvasOffsetX = startX + (target.x - startX) * fraction
                        canvasOffsetY = startY + (target.y - startY) * fraction
                        saveSlotZoom(currentSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                    }
                    canvasOffsetX = target.x
                    canvasOffsetY = target.y
                    saveSlotZoom(currentSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                } finally {
                    if (panAnimationJob === job) {
                        isCanvasAnimating = false
                    }
                    if (panTargetOffset == target) {
                        panTargetOffset = null
                    }
                }
            }
        } else {
            panTargetOffset = null
            canvasOffsetX = target.x
            canvasOffsetY = target.y
            saveSlotZoom(currentSlot, canvasScale, canvasOffsetX, canvasOffsetY)
        }
        return true
    }

    // Key on the live scene and geometry and pass them explicitly into the handler so Compose
    // lambda memoization always re-creates the handler once layout produces a non-null scene.
    DisposableEffect(scene, primaryExtent, scrollState, readingDirection, shouldAnimate, slotZoomMap) {
        val activeScene = scene
        val activeExtent = primaryExtent
        if (activeScene == null || activeExtent <= 0f) {
            onDispose { }
        } else {
            val unregister = currentOnRegisterPanTurnHandler.value { delta ->
                tryPanBeforePageTurn(delta = delta, currentScene = activeScene, pe = activeExtent)
            }
            onDispose { unregister() }
        }
    }

    // The controller clears a completed request. After a swipe, the same index is a new request.
    LaunchedEffect(requestedPage, scene) {
        if (requestedPage != null && scene != null && primaryExtent > 0f) {
            val targetPage = pages.getOrNull(requestedPage)
            if (targetPage != null) {
                val targetSlot = scene.slotIndexOf(PageId(targetPage.stableKey))
                if (targetSlot >= 0) {
                    navigateToSlot(targetSlot, smooth = requestedPageSmooth)
                }
            }
        }
    }

    // Programmatic zoom command
    LaunchedEffect(zoomCommand, scene) {
        val command = zoomCommand ?: return@LaunchedEffect
        if (pages.none { it.readerKey == command.pageKey }) return@LaunchedEffect
        val currentSlot = if (primaryExtent > 0f && scene != null && scene.slotCount > 0) {
            (scrollState.offset / primaryExtent).roundToInt().coerceIn(0, scene.slotCount - 1)
        } else 0
        zoomedSlotIndex = currentSlot
        val targetScale = (canvasScale * command.factor).coerceIn(1f, 5f)
        zoomAnimationJob?.cancel()
        panAnimationJob?.cancel()
        canvasFlingJob?.cancel()
        panTargetOffset = null
        if (shouldAnimate) {
            zoomAnimationJob = coroutineScope.launch {
                val job = currentCoroutineContext().job
                isZoomAnimating = true
                try {
                    animate(
                        initialValue = canvasScale,
                        targetValue = targetScale,
                        animationSpec = tween(200),
                    ) { value, _ ->
                        canvasScale = value
                        if (value <= 1f) {
                            val (initX, initY) = resolveSlotInitialOffsets(currentSlot)
                            canvasOffsetX = initX
                            canvasOffsetY = initY
                        } else {
                            val (panX, panY) = getSlotPanRanges(currentSlot, value)
                            canvasOffsetX = canvasOffsetX.coerceIn(panX)
                            canvasOffsetY = canvasOffsetY.coerceIn(panY)
                        }
                        saveSlotZoom(currentSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                    }
                } finally {
                    if (zoomAnimationJob === job) {
                        isZoomAnimating = false
                    }
                }
            }
        } else {
            canvasScale = targetScale
            if (targetScale <= 1f) {
                val (initX, initY) = resolveSlotInitialOffsets(currentSlot)
                canvasOffsetX = initX
                canvasOffsetY = initY
            } else {
                val (panX, panY) = getSlotPanRanges(currentSlot, targetScale)
                canvasOffsetX = canvasOffsetX.coerceIn(panX)
                canvasOffsetY = canvasOffsetY.coerceIn(panY)
            }
            saveSlotZoom(currentSlot, canvasScale, canvasOffsetX, canvasOffsetY)
        }
    }

    fun handlePull(dragDelta: Float) {
        if (!isPullGestureEnabled || primaryExtent <= 0f) return
        if (scrollState.offset <= 0f && dragDelta < 0f) {
            pullStartDistancePx = (pullStartDistancePx - dragDelta).coerceAtMost(primaryExtent)
            pullEndDistancePx = 0f
        } else if (scrollState.offset >= scrollState.maxOffset && dragDelta > 0f) {
            pullEndDistancePx = (pullEndDistancePx + dragDelta).coerceAtMost(primaryExtent)
            pullStartDistancePx = 0f
        }
    }

    fun handleReleasePull() {
        if (!isPullGestureEnabled) return
        if (pullStartDistancePx >= pullThresholdPx) {
            if (canGoPreviousChapter) onPullChapter(-1)
        } else if (pullEndDistancePx >= pullThresholdPx) {
            if (canGoNextChapter) onPullChapter(1)
        }
        pullStartDistancePx = 0f
        pullEndDistancePx = 0f
    }

    val reverseDoubleTapDrag = LocalReverseReaderDoubleTapDrag.current
    val doubleTapSlop = remember(context) {
        ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .bubbleLookupSurface { area ->
                if (scene == null || primaryExtent <= 0f) return@bubbleLookupSurface null
                val index = (scrollState.offset / primaryExtent).roundToInt()
                if (kotlin.math.abs(scrollState.offset - index * primaryExtent) > 0.5f) return@bubbleLookupSurface null
                val slot = scene.allSlots.getOrNull(index) ?: return@bubbleLookupSurface null
                val (scale, dx, dy) = resolveSlotTransform(index)
                fun x(value: Float) = viewportWidthPx / 2 + (value - viewportWidthPx / 2) * scale + dx
                fun y(value: Float) = viewportHeightPx / 2 + (value - viewportHeightPx / 2) * scale + dy
                slot.placements.mapNotNull { placement ->
                    val b = placement.boundsInSlot
                    sceneBubblePage(area, Rect(x(b.left), y(b.top), x(b.right), y(b.bottom)),
                        pageMap[placement.pageId.value], retainedAssets[placement.pageId], isCropEnabled, imagePipeline)
                }.singleOrNull()
            }
            .tileDrawBridge(adapter.tileStore)
            .animatedDrawBridge(animatedBridge)
            .trackComposeReaderPageCurl(pageCurlState, pageAnimation == ReaderAnimation.SIMULATION)
            .background(Color(fallbackBackgroundColor))
            .onSizeChanged { size ->
                viewportWidthPx = size.width.toFloat()
                viewportHeightPx = size.height.toFloat()
            }
            .pointerInput(isZoomEnabled, readingDirection, scene, shouldAnimate, reverseDoubleTapDrag) {
                var lastTapUpAt = 0L
                var lastTapPosition: Offset? = null
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // A zoom settle still owns the pointer stream. A page-turn settle is different:
                    // keep taps and pinches blocked, but let a single-pointer drag take over once it
                    // crosses touch slop. This preserves the legacy reader's no-delayed-tap rule
                    // while allowing a deliberate opposite swipe to interrupt a running turn.
                    val turnAnimationInFlight = currentSnapAnimationJob.value?.isActive == true
                    val zoomAnimationInFlight = currentZoomAnimationJob.value?.isActive == true
                    if (zoomAnimationInFlight && !turnAnimationInFlight) {
                        down.consume()
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    canvasFlingJob?.cancel()
                    panAnimationJob?.cancel()
                    panTargetOffset = null
                    pullStartDistancePx = 0f
                    pullEndDistancePx = 0f
                    val pe = primaryExtent.coerceAtLeast(1f)
                    var startOffset = scrollState.offset
                    val currentSlot = (startOffset / pe).roundToInt().coerceIn(0, (scene?.slotCount ?: 1) - 1)
                    fun syncSlotTransform(slotIndex: Int) {
                        if (slotIndex == zoomedSlotIndex) return
                        saveSlotZoom(zoomedSlotIndex, canvasScale, canvasOffsetX, canvasOffsetY)
                        val saved = getSlotZoom(slotIndex)
                        if (saved != null) {
                            val (panX, panY) = getSlotPanRanges(slotIndex, saved.scale)
                            canvasScale = saved.scale
                            canvasOffsetX = saved.offsetX.coerceIn(panX)
                            canvasOffsetY = saved.offsetY.coerceIn(panY)
                        } else {
                            canvasScale = 1f
                            val (newInitX, newInitY) = resolveSlotInitialOffsets(slotIndex)
                            canvasOffsetX = newInitX
                            canvasOffsetY = newInitY
                        }
                        zoomedSlotIndex = slotIndex
                    }
                    if (!turnAnimationInFlight) {
                        syncSlotTransform(currentSlot)
                    }
                    var initialSlot = currentSlot
                    var waitingForTurnInterrupt = turnAnimationInFlight
                    var ignoreGesture = false

                    val isDoubleTap = !turnAnimationInFlight && isZoomEnabled && isTapGridDoubleTapCandidate(
                        previousPosition = lastTapPosition,
                        previousTapAt = lastTapUpAt,
                        position = down.position,
                        now = down.uptimeMillis,
                        minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                        timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                        doubleTapSlop = doubleTapSlop,
                    )

                    if (isDoubleTap) {
                        lastTapPosition = null
                        lastTapUpAt = 0L
                        // A double tap zooms the page that is actually on screen, so the turn it
                        // interrupted is settled onto its nearest slot first - otherwise the zoom
                        // animated over a page frozen half way through the turn.
                        val interruptedTurn = snapAnimationJob?.isActive == true
                        snapAnimationJob?.cancel()
                        if (interruptedTurn) {
                            resolveSettledTurnOffset(
                                offset = scrollState.offset,
                                primaryExtent = pe,
                                slotCount = scene?.slotCount ?: 1,
                                maxOffset = scrollState.maxOffset,
                            )?.let { settled ->
                                scrollState.snapTo(settled)
                                scene?.let { current -> updateResourceWindow(current, settled) }
                            }
                        }
                        transitionAnchorSlot = initialSlot
                        zoomedSlotIndex = initialSlot
                        val startScale = canvasScale
                        val startPan = Offset(canvasOffsetX, canvasOffsetY)
                        val center = Offset(viewportWidthPx / 2f, viewportHeightPx / 2f)
                        fun applyScale(scale: Float) {
                            val factor = scale / startScale
                            val (panX, panY) = getSlotPanRanges(initialSlot, scale)
                            val pan = if (scale <= 1f) {
                                val (x, y) = resolveSlotInitialOffsets(initialSlot)
                                Offset(x, y)
                            } else {
                                val focused = startPan * factor + (down.position - center) * (1f - factor)
                                Offset(focused.x.coerceIn(panX), focused.y.coerceIn(panY))
                            }
                            canvasScale = scale
                            canvasOffsetX = pan.x
                            canvasOffsetY = pan.y
                            saveSlotZoom(initialSlot, scale, pan.x, pan.y)
                        }

                        zoomAnimationJob?.cancel()
                        isZoomGestureActive = true
                        val tapped = try {
                            awaitReaderDoubleTapDrag(
                                down = down,
                                viewportHeight = viewportHeightPx,
                                startingScale = startScale,
                                scaleRange = 1f..READER_MAX_ZOOM_SCALE,
                                reverseDirection = reverseDoubleTapDrag,
                                onScale = ::applyScale,
                            )
                        } finally {
                            isZoomGestureActive = false
                        }
                        if (tapped) {
                            val targetScale = if (startScale > 1f) 1f else 2.5f
                            zoomAnimationJob = coroutineScope.launch {
                                if (shouldAnimate) {
                                    isZoomAnimating = true
                                    try {
                                        animate(startScale, targetScale, animationSpec = tween(200)) { scale, _ ->
                                            applyScale(scale)
                                        }
                                    } finally {
                                        isZoomAnimating = false
                                    }
                                } else {
                                    applyScale(targetScale)
                                }
                            }
                        }
                        return@awaitEachGesture
                    }

                    val pageVelocityTracker = VelocityTracker()
                    val canvasVelocityTracker = VelocityTracker()
                    canvasVelocityTracker.addPosition(down.uptimeMillis, down.position)
                    var velocityPosition = 0f
                    val dragState = PagedDragState(readingDirection)
                    var isZoomGesture = false
                    var moved = false
                    var eventTime = down.uptimeMillis
                    var lastPointerTime = down.uptimeMillis
                    var lastPageMoveTime = down.uptimeMillis
                    var lastUpPosition: Offset? = null

                    try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.maxByOrNull { it.uptimeMillis }?.let { eventTime = it.uptimeMillis }
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount == 0) {
                            lastUpPosition = event.changes.firstOrNull { it.id == down.id }?.position
                                ?: event.changes.firstOrNull()?.position
                        }
                        if (event.changes.any { it.isConsumed }) ignoreGesture = true
                        if (waitingForTurnInterrupt) {
                            val activeChange = event.changes.firstOrNull { it.pressed }
                            val primaryDistance = activeChange?.let { change ->
                                if (readingDirection.isVertical) {
                                    abs(change.position.y - down.position.y)
                                } else {
                                    abs(change.position.x - down.position.x)
                                }
                            } ?: 0f
                            val crossedTouchSlop = activeChange != null &&
                                primaryDistance > viewConfiguration.touchSlop
                            if (pressedCount >= 2) {
                                // A pinch that starts during a turn remains blocked and is consumed
                                // until all pointers are released; only a page drag may take over.
                                ignoreGesture = true
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            if (!crossedTouchSlop) {
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            waitingForTurnInterrupt = false
                            // Release the pending target before the controller sees the swipe's landing.
                            // A cancelled turn can return to the same page without another page report.
                            currentOnPageRequestInterrupted()
                            snapAnimationJob?.cancel()
                            startOffset = scrollState.offset
                            initialSlot = (startOffset / pe).roundToInt().coerceIn(0, (scene?.slotCount ?: 1) - 1)
                            syncSlotTransform(initialSlot)
                            // The down began during an animation, so it must never become a tap or
                            // the first half of a delayed double tap after the turn settles.
                            lastTapPosition = null
                            lastTapUpAt = 0L
                        }
                        if (ignoreGesture) {
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        if (isZoomEnabled && pressedCount >= 2) {
                            moved = true
                            if (!isZoomGesture) {
                                // A pinch owns the view: stop the turn and settle on the slot it started on.
                                snapAnimationJob?.cancel()
                                resolveSettledTurnOffset(
                                    offset = scrollState.offset,
                                    primaryExtent = pe,
                                    slotCount = scene?.slotCount ?: 1,
                                    maxOffset = scrollState.maxOffset,
                                )?.let { settled ->
                                    scrollState.snapTo(settled)
                                    scene?.let { current -> updateResourceWindow(current, settled) }
                                }
                                dragState.cancel()
                                pageVelocityTracker.resetTracking()
                                canvasVelocityTracker.resetTracking()
                                scrollState.isDragging = false
                                scrollState.snapTo((initialSlot * pe).coerceIn(0f, scrollState.maxOffset))
                                scene?.let { updateResourceWindow(it, scrollState.offset) }
                                pullStartDistancePx = 0f
                                pullEndDistancePx = 0f
                            }
                            isZoomGesture = true
                            isZoomGestureActive = true
                            zoomedSlotIndex = initialSlot
                            event.changes.forEach { it.consume() }
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            if (pan.x.isFinite() && pan.y.isFinite() && zoom.isFinite()) {
                                val nextScale = (canvasScale * zoom).coerceIn(1f, 5f)
                                canvasScale = nextScale
                                val (nextPanX, nextPanY) = getSlotPanRanges(initialSlot, nextScale)
                                canvasOffsetX = (canvasOffsetX + pan.x).coerceIn(nextPanX)
                                canvasOffsetY = (canvasOffsetY + pan.y).coerceIn(nextPanY)
                                saveSlotZoom(initialSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                            }
                        } else if (pressedCount == 1 && !isZoomGesture) {
                            val change = event.changes.first { it.pressed }
                            val isVertical = readingDirection.isVertical
                            val pan = if (!moved) {
                                // Match the tap grid. Finger jitter must neither move the cover nor be
                                // counted twice when a real drag takes over from a settling animation.
                                val distance = change.position - down.position
                                if (maxOf(abs(distance.x), abs(distance.y)) <= viewConfiguration.touchSlop) continue
                                snapAnimationJob?.cancel()
                                startOffset = scrollState.offset
                                moved = true
                                distance
                            } else {
                                event.calculatePan()
                            }

                            val (panX, panY) = getSlotPanRanges(initialSlot, canvasScale)
                            val primaryDelta = if (isVertical) pan.y else pan.x
                            val crossDelta = if (isVertical) pan.x else pan.y
                            // Content that overflows the viewport in the reading axis — whether from the
                            // layout fit (FIT_HEIGHT widens a page past the screen, native-size mode
                            // exceeds it) or from user zoom — pans within the page first. The drag only
                            // hands off to page navigation once it reaches the content edge:
                            // dragState.dragBy clamps the in-bounds portion into the pan and converts
                            // the leftover past the pan range into a page turn. Content that fits the
                            // viewport resolves a degenerate pan range, so the whole drag feeds
                            // navigation, preserving plain swipe-to-flip for fit pages.
                            val movement = dragState.dragBy(
                                delta = primaryDelta,
                                contentOffset = if (isVertical) canvasOffsetY else canvasOffsetX,
                                range = if (isVertical) panY else panX,
                            )
                            if (isVertical) {
                                canvasOffsetY = movement.contentOffset
                                if (crossDelta.isFinite()) {
                                    canvasOffsetX = (canvasOffsetX + crossDelta).coerceIn(panX)
                                }
                            } else {
                                canvasOffsetX = movement.contentOffset
                                if (crossDelta.isFinite()) {
                                    canvasOffsetY = (canvasOffsetY + crossDelta).coerceIn(panY)
                                }
                            }
                            if (isSlotPannable(initialSlot, canvasScale)) {
                                saveSlotZoom(initialSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                            }

                            if (movement.pageDelta != 0f) {
                                isCanvasPanning = false
                                // The page the gesture started from anchors cover/curl visuals until
                                // the release snap settles on its target slot.
                                transitionAnchorSlot = initialSlot
                                if (movement.resetVelocity) {
                                    pageVelocityTracker.resetTracking()
                                    if (lastPointerTime < change.uptimeMillis) {
                                        val seedTime = maxOf(
                                            lastPointerTime,
                                            change.uptimeMillis - PAGED_RELEASE_HOLD_CUTOFF_MS,
                                        )
                                        pageVelocityTracker.addPosition(seedTime, Offset.Zero)
                                    }
                                    velocityPosition = movement.pageDelta
                                } else {
                                    velocityPosition += movement.pageDelta
                                }
                                pageVelocityTracker.addPosition(change.uptimeMillis, Offset(velocityPosition, 0f))
                                lastPageMoveTime = change.uptimeMillis
                                scrollState.isDragging = true
                                val desiredOffset = startOffset + dragState.pageOffset
                                val maxScroll = scrollState.maxOffset
                                val newOffset = desiredOffset.coerceIn(0f, maxScroll)
                                scrollState.snapTo(newOffset)
                                scene?.let { updateResourceWindow(it, newOffset) }
                                pullStartDistancePx = 0f
                                pullEndDistancePx = 0f
                                if (desiredOffset < 0f) {
                                    handlePull(desiredOffset)
                                } else if (desiredOffset > maxScroll) {
                                    handlePull(desiredOffset - maxScroll)
                                }
                            } else if (isSlotPannable(initialSlot, canvasScale)) {
                                isCanvasPanning = true
                                canvasVelocityTracker.addPosition(change.uptimeMillis, change.position)
                            }
                            lastPointerTime = change.uptimeMillis

                            if ((primaryDelta.isFinite() && primaryDelta != 0f) ||
                                (crossDelta.isFinite() && crossDelta != 0f)
                            ) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    } finally {
                        isZoomGestureActive = false
                        isCanvasPanning = false
                    }

                    val heldTooLong = eventTime - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                    val upExceededSlop = lastUpPosition?.let { upPos ->
                        maxOf(abs(upPos.x - down.position.x), abs(upPos.y - down.position.y)) >
                            viewConfiguration.touchSlop
                    } == true
                    if (!turnAnimationInFlight &&
                        !ignoreGesture &&
                        !moved &&
                        !upExceededSlop &&
                        !heldTooLong &&
                        !isZoomGesture &&
                        dragState.pageOffset == 0f
                    ) {
                        lastTapPosition = down.position
                        lastTapUpAt = eventTime
                    } else {
                        lastTapPosition = null
                        lastTapUpAt = 0L
                    }

                    scrollState.isDragging = false
                    handleReleasePull()

                    if (!isZoomGesture && scene != null && scene.slotCount > 0) {
                        // A takeover can end back at its starting touch position halfway between slots.
                        val needsSettle = moved && scrollState.offset != initialSlot * pe
                        if (dragState.pageOffset != 0f || needsSettle) {
                            // Never inject a duplicate (eventTime, velocityPosition) plateau sample into
                            // Compose's LSQ2 VelocityTracker: on a fast 2-move swipe that creates a
                            // concave peak whose endpoint derivative flips negative and turns backward.
                            // Instead, suppress fling velocity when the finger dwelled motionless before lift.
                            val forwardVelocity = resolvePagedReleaseVelocity(
                                rawVelocity = pageVelocityTracker.calculateVelocity().x,
                                releaseTimeMs = eventTime,
                                lastMoveTimeMs = lastPageMoveTime,
                            )
                            val targetSlot = dragState.resolveTargetSlot(
                                currentSlot = initialSlot,
                                pageExtent = pe,
                                forwardVelocity = forwardVelocity,
                                totalSlots = scene.slotCount,
                            )
                            val targetOffset = (targetSlot * pe).coerceIn(0f, scrollState.maxOffset)
                            snapAnimationJob = coroutineScope.launch {
                                scrollState.isFlinging = true
                                try {
                                    if (shouldAnimate) {
                                        animate(
                                            initialValue = scrollState.offset,
                                            targetValue = targetOffset,
                                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                        ) { value, _ ->
                                            scrollState.snapTo(value)
                                            updateResourceWindow(scene, value)
                                        }
                                    } else {
                                        scrollState.snapTo(targetOffset)
                                        updateResourceWindow(scene, targetOffset)
                                    }
                                    if (targetSlot != initialSlot) {
                                        saveSlotZoom(initialSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                                        val saved = getSlotZoom(targetSlot)
                                        if (saved != null) {
                                            val (panX, panY) = getSlotPanRanges(targetSlot, saved.scale)
                                            canvasScale = saved.scale
                                            canvasOffsetX = saved.offsetX.coerceIn(panX)
                                            canvasOffsetY = saved.offsetY.coerceIn(panY)
                                        } else {
                                            canvasScale = 1f
                                            val (newInitX, newInitY) = resolveSlotInitialOffsets(targetSlot)
                                            canvasOffsetX = newInitX
                                            canvasOffsetY = newInitY
                                        }
                                        zoomedSlotIndex = targetSlot
                                    }
                                    transitionAnchorSlot = targetSlot
                                } finally {
                                    scrollState.isFlinging = false
                                }
                            }
                        } else if (isSlotPannable(initialSlot, canvasScale)) {
                            val vel = canvasVelocityTracker.calculateVelocity()
                            val (panRangeX, panRangeY) = getSlotPanRanges(initialSlot, canvasScale)
                            val canFlingX = abs(vel.x) >= PAGED_CANVAS_FLING_MIN_VELOCITY_PX_PER_SEC &&
                                panRangeX.endInclusive > panRangeX.start + 0.5f &&
                                ((vel.x < 0f && canvasOffsetX > panRangeX.start + 0.5f) ||
                                    (vel.x > 0f && canvasOffsetX < panRangeX.endInclusive - 0.5f))
                            val canFlingY = abs(vel.y) >= PAGED_CANVAS_FLING_MIN_VELOCITY_PX_PER_SEC &&
                                panRangeY.endInclusive > panRangeY.start + 0.5f &&
                                ((vel.y < 0f && canvasOffsetY > panRangeY.start + 0.5f) ||
                                    (vel.y > 0f && canvasOffsetY < panRangeY.endInclusive - 0.5f))
                            if (canFlingX || canFlingY) {
                                canvasFlingJob?.cancel()
                                canvasFlingJob = coroutineScope.launch {
                                    val job = currentCoroutineContext().job
                                    isCanvasFlinging = true
                                    try {
                                        val xJob = if (canFlingX) {
                                            launch {
                                                AnimationState(
                                                    initialValue = canvasOffsetX,
                                                    initialVelocity = vel.x,
                                                ).animateDecay(flingDecay) {
                                                    val clamped = value.coerceIn(panRangeX)
                                                    canvasOffsetX = clamped
                                                    saveSlotZoom(initialSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                                                    if (clamped != value ||
                                                        abs(velocity) <= PAGED_CANVAS_FLING_STOP_VELOCITY_PX_PER_SEC
                                                    ) {
                                                        cancelAnimation()
                                                    }
                                                }
                                            }
                                        } else {
                                            null
                                        }
                                        val yJob = if (canFlingY) {
                                            launch {
                                                AnimationState(
                                                    initialValue = canvasOffsetY,
                                                    initialVelocity = vel.y,
                                                ).animateDecay(flingDecay) {
                                                    val clamped = value.coerceIn(panRangeY)
                                                    canvasOffsetY = clamped
                                                    saveSlotZoom(initialSlot, canvasScale, canvasOffsetX, canvasOffsetY)
                                                    if (clamped != value ||
                                                        abs(velocity) <= PAGED_CANVAS_FLING_STOP_VELOCITY_PX_PER_SEC
                                                    ) {
                                                        cancelAnimation()
                                                    }
                                                }
                                            }
                                        } else {
                                            null
                                        }
                                        xJob?.join()
                                        yJob?.join()
                                    } finally {
                                        if (canvasFlingJob === job) {
                                            isCanvasFlinging = false
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
    ) {
        // Stable viewport semantics (improvement plan §5.2): the node describes the settled
        // page window — never the per-frame offset — and offers previous/next page (plus
        // chapter, where supported) custom actions reusing [navigateToSlot] and
        // [onPullChapter]. First/last pages simply do not offer the impossible action.
        val settledPages = remember(lastReportedPages) {
            lastReportedPages?.let { (lowerKey, upperKey, _) ->
                val lowerIndex = pages.indexOfFirst { it.readerKey == lowerKey }
                val upperIndex = pages.indexOfFirst { it.readerKey == upperKey }
                if (lowerIndex >= 0 && upperIndex >= 0) SceneSettledPages(lowerIndex, upperIndex) else null
            }
        }

        fun settledActiveSlot(): Int = lastReportedPages?.third?.let { key ->
            pages.firstOrNull { it.readerKey == key }?.let { scene?.slotIndexOf(PageId(it.stableKey)) }
        } ?: -1

        fun canPanCurrentSlot(delta: Int): Boolean {
            if (!currentPanBeforePageTurnEnabled.value) return false
            val activeSlot = settledActiveSlot()
            if (activeSlot < 0 || scene == null || viewportWidthPx <= 0f || viewportHeightPx <= 0f) return false
            val transform = resolveSlotTransform(activeSlot)
            val (panX, panY) = getSlotPanRanges(activeSlot, transform.scale)
            return org.skepsun.kototoro.reader.core.PagedPanStepResolver.resolveNextPanStep(
                delta = delta,
                readingDirection = readingDirection,
                currentOffsetX = transform.offsetX,
                currentOffsetY = transform.offsetY,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = viewportWidthPx,
                viewportHeight = viewportHeightPx,
            ) != null
        }

        val canPanPrevious by remember(scene, sceneRevision, readingDirection, viewportWidthPx, viewportHeightPx) {
            derivedStateOf { canPanCurrentSlot(-1) }
        }
        val canPanNext by remember(scene, sceneRevision, readingDirection, viewportWidthPx, viewportHeightPx) {
            derivedStateOf { canPanCurrentSlot(1) }
        }

        val viewportActions = SceneReaderViewportActions(
            canPreviousPage = settledActiveSlot() > 0 || canPanPrevious,
            canNextPage = (scene != null && settledActiveSlot() in 0 until (scene.slotCount - 1)) || canPanNext,
            onPreviousPage = {
                if (currentPanBeforePageTurnEnabled.value && tryPanBeforePageTurn(-1, scene, primaryExtent)) {
                    return@SceneReaderViewportActions
                }
                val slot = settledActiveSlot()
                if (slot > 0) navigateToSlot(slot - 1, smooth = true)
            },
            onNextPage = {
                if (currentPanBeforePageTurnEnabled.value && tryPanBeforePageTurn(1, scene, primaryExtent)) {
                    return@SceneReaderViewportActions
                }
                val slot = settledActiveSlot()
                if (slot in 0 until ((scene?.slotCount ?: 0) - 1)) navigateToSlot(slot + 1, smooth = true)
            },
            canPreviousChapter = canGoPreviousChapter,
            canNextChapter = canGoNextChapter,
            onPreviousChapter = { onPullChapter(-1) },
            onNextChapter = { onPullChapter(1) },
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .sceneReaderViewportSemantics(
                    testTag = SceneReaderViewportSemantics.PAGED_VIEWPORT_TEST_TAG,
                    totalPages = pages.size,
                    settled = settledPages,
                    actions = viewportActions,
                )
                .graphicsLayer {
                    alpha = if (lastAnchoredSlot >= 0) 1f else 0f
                }
                .drawWithContent {
                    scaledCache?.beginDraw()
                    // Header/decode geometry can change after the asset snapshot was published.
                    sceneRevision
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
                    if (scene != null && viewportWidthPx > 0f && viewportHeightPx > 0f) {
                        val currentOffset = scrollState.offset
                        val vp = if (readingDirection.isHorizontal) {
                            ReaderViewport(FloatRect.fromLtwh(currentOffset, 0f, viewportWidthPx, viewportHeightPx))
                        } else {
                            ReaderViewport(FloatRect.fromLtwh(0f, currentOffset, viewportWidthPx, viewportHeightPx))
                        }
                        val frame = scene.resolve(vp)

                        val allVisiblePageIds = HashSet<PageId>(frame.visibleNodes.size)

                        val isVerticalAxis = readingDirection.isVertical
                        val isMirrored = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
                        val primaryExtentPx = if (isVerticalAxis) viewportHeightPx else viewportWidthPx
                        val motion = resolveSceneTransitionMotion(
                            currentOffset = currentOffset,
                            primaryExtentPx = primaryExtentPx,
                            anchorSlot = transitionAnchorSlot,
                            isScrollInProgress = scrollState.isScrollInProgress,
                        )
                        val isCurlUnfolding = resolvePageCurlUnfolding(
                            settledPage = transitionAnchorSlot,
                            targetPage = motion.currentSlot,
                            horizontalDragFraction = pageCurlState.horizontalDragFraction,
                            isReadingReversed = isMirrored,
                            verticalDragFraction = pageCurlState.verticalDragFraction,
                            isVertical = isVerticalAxis,
                        )

                        // Slots are drawn back to front so the cover and curl layering reads correctly.
                        // The slide style resolves zIndex 0 everywhere, which keeps plain slot order.
                        // The candidate set comes from the scene's O(1) range location on the fixed
                        // slot stride, so long chapters no longer pay a full linear scan per frame.
                        val coverPinnedSlot = if (transitionStyle == ScenePageTransition.COVER) {
                            sceneCoverPinnedSlot(transitionAnchorSlot, currentOffset, primaryExtentPx)
                        } else {
                            null
                        }
                        val drawableSlots = scene.slotsIntersecting(vp.bounds)
                            .map { slot ->
                                val transition = if (transitionStyle == ScenePageTransition.COVER) {
                                    // The earlier slot stays in front even at the end of a canceled turn.
                                    ScenePageTransform(zIndex = advancedPagerZIndex(slot.slotIndex))
                                } else {
                                    resolveSceneSlotTransition(
                                        slotIndex = slot.slotIndex,
                                        motion = motion,
                                        style = transitionStyle,
                                        readingDirection = readingDirection,
                                        isCurlUnfolding = isCurlUnfolding,
                                    )
                                }
                                slot to transition
                            }
                            .sortedBy { (_, transition) -> transition.zIndex }

                        for ((slot, transition) in drawableSlots) {
                            val slotIndex = slot.slotIndex
                            val slotColor = resolveSlotBackgroundColor(slot)
                            val (baseScreenX, baseScreenY) = when (readingDirection) {
                                SceneReadingDirection.LEFT_TO_RIGHT -> {
                                    (slotIndex * viewportWidthPx - currentOffset) to 0f
                                }
                                SceneReadingDirection.RIGHT_TO_LEFT -> {
                                    (currentOffset - slotIndex * viewportWidthPx) to 0f
                                }
                                SceneReadingDirection.TOP_TO_BOTTOM -> {
                                    0f to (slotIndex * viewportHeightPx - currentOffset)
                                }
                            }
                            // Screen shift of the slot during a transition, in pixels. The scene
                            // host already moves every slot with the paging offset, so the shift is
                            // a correction on top of that scroll motion rather than an absolute
                            // translation: CURL's translation cancels the scroll to keep the
                            // folding page pinned at the viewport (classic stationary fold), while
                            // COVER pins the static page at the viewport so the active page on top
                            // tracks the finger over it - forward reveals the entering page beneath
                            // the departing one, backward slides the entering page over the page
                            // being left. SLIDE resolves zero like the renderer.
                            val slotShiftPx = when (transitionStyle) {
                                ScenePageTransition.SLIDE -> 0f
                                ScenePageTransition.CURL -> transition.translationFactor * primaryExtentPx
                                ScenePageTransition.COVER -> if (slotIndex == coverPinnedSlot) {
                                    if (isVerticalAxis) -baseScreenY else -baseScreenX
                                } else {
                                    0f
                                }
                            }
                            val slotScreenX = baseScreenX + if (isVerticalAxis) 0f else slotShiftPx
                            val slotScreenY = baseScreenY + if (isVerticalAxis) slotShiftPx else 0f
                            val (slotScale, slotPanX, slotPanY) = resolveSlotTransform(slotIndex)
                            val slotCenter = Offset(
                                slotScreenX + viewportWidthPx / 2f,
                                slotScreenY + viewportHeightPx / 2f,
                            )
                            // Only what the screen shows: a neighbour slot at scale 1 would otherwise
                            // draw (and texture) its entire page.
                            val slotNodes = slot.screenVisibleContentNodes(
                                screenViewportBounds = vp.bounds,
                                scale = slotScale,
                                offsetX = slotPanX,
                                offsetY = slotPanY,
                                isPinnedToViewport = slotIndex == coverPinnedSlot,
                                isRightToLeft = isMirrored,
                            )
                            slotNodes.forEach { allVisiblePageIds.add(it.pageId) }
                            val slotRect = Rect(
                                left = slotScreenX,
                                top = slotScreenY,
                                right = slotScreenX + viewportWidthPx,
                                bottom = slotScreenY + viewportHeightPx,
                            )
                            val curlGeometry = ScenePageTransitionRenderer.resolveCurlGeometry(
                                size = Size(viewportWidthPx, viewportHeightPx),
                                transform = transition,
                                downFraction = pageCurlState.downFraction,
                                horizontalDragFraction = pageCurlState.horizontalDragFraction,
                                isVertical = isVerticalAxis,
                                isReversed = isMirrored,
                            )

                            fun DrawScope.drawSlotBody() {
                                drawRect(
                                    color = Color(slotColor),
                                    topLeft = Offset(slotScreenX, slotScreenY),
                                    size = Size(viewportWidthPx, viewportHeightPx),
                                )
                                if (slotNodes.isNotEmpty()) {
                                    // The transition shift is included here so the image content
                                    // moves together with the slot edge (background, clip and fold
                                    // origin); before this the fold/cover edge travelled while the
                                    // bitmap stayed on its scene coordinates, so only the edges
                                    // appeared to animate.
                                    withTransform({
                                        translate(slotPanX + if (isVerticalAxis) 0f else slotShiftPx, slotPanY + if (isVerticalAxis) slotShiftPx else 0f)
                                        scale(slotScale, slotScale, pivot = slotCenter)
                                    }) {
                                        @Suppress("UNUSED_EXPRESSION")
                                        scaledCacheRevisionState?.value
                                        drawFrameNodes(
                                            frame = frame.copy(visibleNodes = slotNodes),
                                            seamPolicy = PageSeamPolicy.Zero,
                                            viewportScrollX = if (readingDirection == SceneReadingDirection.LEFT_TO_RIGHT) currentOffset else 0f,
                                            viewportScrollY = if (readingDirection.isVertical) currentOffset else 0f,
                                            placeholderColor = Color(slotColor),
                                            imageColorFilter = imageColorFilter,
                                            readerAssetProvider = { id: PageId -> retainedAssets[id] },
                                            animatedBridge = animatedBridge,
                                            scalingConfig = scalingConfig,
                                            scaledCache = scaledCache,
                                            isInteracting = scrollState.isDragging ||
                                                scrollState.isFlinging ||
                                                isZoomGestureActive ||
                                                isZoomAnimating ||
                                                isCanvasPanning ||
                                                isCanvasFlinging ||
                                                isCanvasAnimating,
                                            canvasScale = slotScale,
                                            screenPositionProvider = if (isMirrored) {
                                                { node: VisibleNode ->
                                                    val placement = slot.placements.firstOrNull { it.pageId == node.pageId }
                                                    val boundsInSlot = placement?.boundsInSlot ?: node.sceneBounds
                                                    val screenX = currentOffset - slotIndex * viewportWidthPx + boundsInSlot.left
                                                    val screenY = boundsInSlot.top
                                                    Offset(screenX, screenY)
                                                }
                                            } else null,
                                        )
                                    }
                                }
                            }

                            val layerPaint = if (transition.alpha < 1f) {
                                Paint().apply { alpha = transition.alpha }
                            } else {
                                null
                            }
                            if (layerPaint != null) {
                                drawIntoCanvas { canvas -> canvas.saveLayer(slotRect, layerPaint) }
                            }
                            withTransform({
                                clipRect(
                                    left = slotScreenX,
                                    top = slotScreenY,
                                    right = slotScreenX + viewportWidthPx,
                                    bottom = slotScreenY + viewportHeightPx,
                                )
                            }) {
                                if (curlGeometry != null) {
                                    // Fold paths are slot-local; shift them into screen space so the body
                                    // (which draws in scene-derived screen coordinates) can be clipped
                                    // and mirrored without a second coordinate convention.
                                    val origin = Offset(slotScreenX, slotScreenY)
                                    val frontPath = curlGeometry.frontPath.toPath().apply { translate(origin) }
                                    val backPath = curlGeometry.backPath.toPath().apply { translate(origin) }
                                    val curlPivot = curlGeometry.bottomCurlOffset + origin
                                    val shadowProgress = (
                                        1f - abs(curlGeometry.curlLineVector.y) / viewportHeightPx.coerceAtLeast(1f)
                                        ).coerceIn(0f, 1f)
                                    clipPath(frontPath) {
                                        drawSlotBody()
                                    }
                                    withTransform({
                                        if (isVerticalAxis) {
                                            scale(1f, -1f, pivot = curlPivot)
                                            rotateRad(-curlGeometry.angle, pivot = curlPivot)
                                        } else {
                                            scale(-1f, 1f, pivot = curlPivot)
                                            rotateRad(curlGeometry.angle, pivot = curlPivot)
                                        }
                                    }) {
                                        drawPath(
                                            path = backPath,
                                            color = Color.Black.copy(alpha = 0.12f + shadowProgress * 0.12f),
                                            style = Stroke(width = 18f),
                                        )
                                        clipPath(backPath) {
                                            drawSlotBody()
                                            drawRect(
                                                color = Color.White.copy(alpha = 0.1f),
                                                topLeft = Offset(slotScreenX, slotScreenY),
                                                size = Size(viewportWidthPx, viewportHeightPx),
                                            )
                                        }
                                    }
                                } else {
                                    drawSlotBody()
                                }
                                if (transition.revealedPageShade > 0f) {
                                    drawRect(
                                        color = Color.Black.copy(alpha = transition.revealedPageShade),
                                        topLeft = Offset(slotScreenX, slotScreenY),
                                        size = Size(viewportWidthPx, viewportHeightPx),
                                    )
                                }
                            }
                            if (layerPaint != null) {
                                drawIntoCanvas { canvas -> canvas.restore() }
                            }
                        }
                        animatedBridge.updateVisiblePages(allVisiblePageIds)
                    }
                    drawContent()
                },
        )

        // The overlay positions track the paging offset, which changes every frame during a turn.
        // Reading it in composition only while some page still lacks an asset keeps the settled,
        // fully-loaded case free of per-frame recomposition - the common case while reading.
        val hasPendingPageAssets = remember(scene, retainedAssets) {
            scene?.allSlots?.any { slot ->
                slot.placements.any { retainedAssets[it.pageId] == null }
            } == true
        }
        val observedPagingOffset = if (hasPendingPageAssets) scrollState.offset else 0f
        val observedAnchorSlot = if (hasPendingPageAssets) transitionAnchorSlot else 0
        val observedScrolling = hasPendingPageAssets && scrollState.isScrollInProgress

        val loadingPlacements = remember(
            scene,
            sceneRevision,
            hasPendingPageAssets,
            observedPagingOffset,
            transitionStyle,
            observedAnchorSlot,
            observedScrolling,
            viewportWidthPx,
            viewportHeightPx,
            retainedAssets,
            canvasScale,
            canvasOffsetX,
            canvasOffsetY,
            zoomedSlotIndex,
        ) {
            if (!hasPendingPageAssets || viewportWidthPx <= 0f || viewportHeightPx <= 0f || scene == null) {
                emptyList()
            } else {
                val currentOffset = observedPagingOffset
                val vp = if (readingDirection.isHorizontal) {
                    ReaderViewport(FloatRect.fromLtwh(currentOffset, 0f, viewportWidthPx, viewportHeightPx))
                } else {
                    ReaderViewport(FloatRect.fromLtwh(0f, currentOffset, viewportWidthPx, viewportHeightPx))
                }
                val primaryExtentPx = if (readingDirection.isVertical) viewportHeightPx else viewportWidthPx
                val loadingMotion = resolveSceneTransitionMotion(
                    currentOffset = currentOffset,
                    primaryExtentPx = primaryExtentPx,
                    anchorSlot = observedAnchorSlot,
                    isScrollInProgress = observedScrolling,
                )
                val coverPinnedSlot = if (transitionStyle == ScenePageTransition.COVER) {
                    sceneCoverPinnedSlot(observedAnchorSlot, currentOffset, primaryExtentPx)
                } else {
                    null
                }
                val items = mutableListOf<Triple<PageId, Float, Float>>()
                // The scene's range query bounds the loop to the visible window: long chapters
                // previously re-scanned every slot on each tracked offset change.
                for (slot in scene.slotsIntersecting(vp.bounds)) {
                    val slotIndex = slot.slotIndex
                    val (baseScreenX, baseScreenY) = when (readingDirection) {
                        SceneReadingDirection.LEFT_TO_RIGHT -> (slotIndex * viewportWidthPx - currentOffset) to 0f
                        SceneReadingDirection.RIGHT_TO_LEFT -> (currentOffset - slotIndex * viewportWidthPx) to 0f
                        SceneReadingDirection.TOP_TO_BOTTOM -> 0f to (slotIndex * viewportHeightPx - currentOffset)
                    }
                    // Loading and error overlays follow the page while a cover or curl transition
                    // moves it, so a slow page does not report progress from the wrong position.
                    // The shift rule mirrors the draw-phase slot loop so the overlays stay glued
                    // to the same edge as the page content.
                    val loadingTransition = resolveSceneSlotTransition(
                        slotIndex = slotIndex,
                        motion = loadingMotion,
                        style = transitionStyle,
                        readingDirection = readingDirection,
                    )
                    val loadingShiftPx = when (transitionStyle) {
                        ScenePageTransition.SLIDE -> 0f
                        ScenePageTransition.CURL -> loadingTransition.translationFactor *
                            (if (readingDirection.isVertical) viewportHeightPx else viewportWidthPx)
                        ScenePageTransition.COVER -> if (slotIndex == coverPinnedSlot) {
                            if (readingDirection.isVertical) -baseScreenY else -baseScreenX
                        } else {
                            0f
                        }
                    }
                    val slotScreenX = baseScreenX + if (readingDirection.isVertical) 0f else loadingShiftPx
                    val slotScreenY = baseScreenY + if (readingDirection.isVertical) loadingShiftPx else 0f
                    val (slotScale, slotPanX, slotPanY) = resolveSlotTransform(slotIndex)
                    val slotCenter = Offset(
                        slotScreenX + viewportWidthPx / 2f,
                        slotScreenY + viewportHeightPx / 2f,
                    )
                    for (placement in slot.placements) {
                        if (retainedAssets[placement.pageId] == null) {
                            val unscaledCenterX = slotScreenX + placement.boundsInSlot.left + placement.boundsInSlot.width / 2f
                            val unscaledCenterY = slotScreenY + placement.boundsInSlot.top + placement.boundsInSlot.height / 2f
                            val pageCenterX = slotCenter.x + (unscaledCenterX - slotCenter.x) * slotScale + slotPanX
                            val pageCenterY = slotCenter.y + (unscaledCenterY - slotCenter.y) * slotScale + slotPanY
                            if (pageCenterX in -viewportWidthPx..(viewportWidthPx * 2f) &&
                                pageCenterY in -viewportHeightPx..(viewportHeightPx * 2f)
                            ) {
                                items.add(Triple(placement.pageId, pageCenterX, pageCenterY))
                            }
                        }
                    }
                }
                items
            }
        }

        // Break pages are rendered to bitmaps and drawn by the scene like any page, so they animate with it.
        SceneChapterBreakCaptures(pages, adapter, viewportWidthPx, viewportHeightPx, fallbackBackgroundColor)

        // Per-page Loading & Error UI positioned at the center of each loading page
        for ((pageId, centerX, centerY) in loadingPlacements) {
            if (pageMap[pageId.value]?.isChapterBreak == true) continue
            key(pageId) {
                CenteredOverlay(
                    centerX = centerX,
                    centerY = centerY,
                ) {
                    SceneReaderPageLoadOverlay(
                        pipeline = adapter,
                        pageId = pageId,
                        page = pageLookup(pageId),
                        onRetryError = onRetryError,
                        onShowErrorDetails = onShowErrorDetails,
                        resolveErrorStringId = resolveErrorStringId,
                        onRetry = { coroutineScope.launch { adapter.retryAsset(pageId) } },
                    )
                }
            }
        }

        // Chapter Pull feedback
        val isVertical = readingDirection.isVertical
        val isRtl = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT
        val prevAlignment = if (isVertical) Alignment.TopCenter else if (isRtl) Alignment.CenterEnd else Alignment.CenterStart
        val nextAlignment = if (isVertical) Alignment.BottomCenter else if (isRtl) Alignment.CenterStart else Alignment.CenterEnd
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullStartDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoPreviousChapter) R.string.pull_to_prev_chapter else R.string.pull_top_no_prev),
            modifier = Modifier.align(prevAlignment),
        )
        WebtoonPullFeedback(
            progress = if (pullThresholdPx > 0f) pullEndDistancePx / pullThresholdPx else 0f,
            text = stringResource(if (canGoNextChapter) R.string.pull_to_next_chapter else R.string.pull_bottom_no_next),
            modifier = Modifier.align(nextAlignment),
        )

        pageOverlay()
    }
}

/**
 * Paging motion of the scene at [currentOffset], expressed in the slot-order convention the
 * transition seam understands: [PagedMotionSnapshot.offsetFraction] is positive while the reader
 * advances to the next slot in reading order, whatever the physical direction is.
 */
private fun resolveSceneTransitionMotion(
    currentOffset: Float,
    primaryExtentPx: Float,
    anchorSlot: Int,
    isScrollInProgress: Boolean,
): PagedMotionSnapshot {
    val position = if (primaryExtentPx > 0f) currentOffset / primaryExtentPx else 0f
    val nearestSlot = position.roundToInt()
    return PagedMotionSnapshot(
        currentSlot = nearestSlot,
        settledSlot = anchorSlot,
        targetSlot = nearestSlot,
        offsetFraction = position - nearestSlot,
        isScrollInProgress = isScrollInProgress,
    )
}

/** Resolves one slot's transition transform from scene state. */
private fun resolveSceneSlotTransition(
    slotIndex: Int,
    motion: PagedMotionSnapshot,
    style: ScenePageTransition,
    readingDirection: SceneReadingDirection,
    isCurlUnfolding: Boolean = false,
): ScenePageTransform = ScenePageTransitionRenderer.transformFor(
    transition = style,
    input = PagedTransitionResolver.resolve(
        snapshot = motion,
        slotIndex = slotIndex,
        direction = readingDirection,
        isCurlUnfolding = isCurlUnfolding,
    ),
    isVertical = readingDirection.isVertical,
    isReversed = readingDirection == SceneReadingDirection.RIGHT_TO_LEFT,
)

internal const val PAGED_RELEASE_HOLD_CUTOFF_MS = 60L
internal const val PAGED_CANVAS_FLING_FRICTION = 1.5f
internal const val PAGED_CANVAS_FLING_MIN_VELOCITY_PX_PER_SEC = 50f
internal const val PAGED_CANVAS_FLING_STOP_VELOCITY_PX_PER_SEC = 35f

@Composable
internal fun rememberDeviceTotalRamBytes(context: Context): Long = remember(context) {
    runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.totalMem.coerceAtLeast(0L)
        } else {
            0L
        }
    }.getOrDefault(0L)
}

/**
 * Returns the page-turn release velocity, suppressing fling inertia when the finger dwelled
 * motionless at the lift position for at least [holdCutoffMs].
 */
internal fun resolvePagedReleaseVelocity(
    rawVelocity: Float,
    releaseTimeMs: Long,
    lastMoveTimeMs: Long,
    holdCutoffMs: Long = PAGED_RELEASE_HOLD_CUTOFF_MS,
): Float {
    if (!rawVelocity.isFinite()) return 0f
    val dwellMs = (releaseTimeMs - lastMoveTimeMs).coerceAtLeast(0L)
    return if (dwellMs >= holdCutoffMs) 0f else rawVelocity
}

private data class PagedSlotZoom(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
)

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
