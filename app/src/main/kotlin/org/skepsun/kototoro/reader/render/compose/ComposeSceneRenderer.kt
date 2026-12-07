package org.skepsun.kototoro.reader.render.compose

import android.graphics.Bitmap
import android.os.Build
import android.os.Trace
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.skepsun.kototoro.reader.core.FloatRect
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ReaderViewport
import org.skepsun.kototoro.reader.core.VerticalReaderScene
import org.skepsun.kototoro.reader.core.ViewportMotion
import org.skepsun.kototoro.reader.core.VisibleNode
import org.skepsun.kototoro.reader.image.ReaderImageAsset
import org.skepsun.kototoro.reader.image.ReaderScaledBitmapCache
import org.skepsun.kototoro.reader.image.ReaderScalingConfig
import org.skepsun.kototoro.reader.image.TileGrid
import org.skepsun.kototoro.reader.image.TileSpec
import org.skepsun.kototoro.reader.image.TileSplit
import org.skepsun.kototoro.reader.image.TileStore
import org.skepsun.kototoro.reader.image.drawScaledReaderImage
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Candidate A (Strategic Primary): High-performance Compose Scene Renderer for Webtoon.
 *
 * Implements ADR 0002:
 * 1. Restricts high-frequency scroll state consumption strictly to the Draw Phase (bypassing
 *    Composition and Layout phases entirely during touch drags and flings).
 * 2. Directly consumes [VerticalReaderScene.resolve] to draw only intersecting pages (O(visible)).
 * 3. Reading semantics remain in the scene frame and are not recomputed by the renderer.
 */
@Composable
fun ComposeSceneRenderer(
    scene: VerticalReaderScene,
    modifier: Modifier = Modifier,
    initialScrollY: Float = 0f,
    scrollState: ComposeSceneScrollState = rememberComposeSceneScrollState(initialScrollY),
    placeholderColor: Color = Color.DarkGray,
    imageColorFilter: ColorFilter? = null,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    canvasScale: Float = 1f,
    isZoomInteracting: Boolean = false,
    assetProvider: (PageId) -> ImageBitmap? = { null },
    readerAssetProvider: ((PageId) -> ReaderImageAsset?)? = null,
    tileStore: TileStore? = null,
    animatedBridge: AnimatedDrawBridge? = remember { AnimatedDrawBridge() },
    onScrollProgressChanged: (scrollY: Float, maxScrollY: Float) -> Unit = { _, _ -> },
    onMotionChanged: (ViewportMotion) -> Unit = {},
    onOverScroll: ((deltaY: Float) -> Unit)? = null,
    onReleaseOverScroll: (() -> Unit)? = null,
    /**
     * Drawn over the scene inside the node that owns the scroll gesture, so a drag that starts on
     * an overlay (a loading indicator, an error card) still scrolls: as a sibling above the
     * renderer the overlay would win the hit test and swallow it.
     */
    content: @Composable BoxScope.() -> Unit = {},
) {
    var viewportWidth by remember { mutableFloatStateOf(0f) }
    var viewportHeight by remember { mutableFloatStateOf(0f) }

    AnimatedDrawBridgeLifecycle(animatedBridge)

    // The gesture below outlives recompositions (it restarts only for a new scene or scroll state), so it reads
    // the callbacks through these: otherwise a pull would act on the chapter state of when the scene was built.
    val latestOnScrollProgressChanged by rememberUpdatedState(onScrollProgressChanged)
    val latestOnMotionChanged by rememberUpdatedState(onMotionChanged)
    val latestOnOverScroll by rememberUpdatedState(onOverScroll)
    val latestOnReleaseOverScroll by rememberUpdatedState(onReleaseOverScroll)

    val coroutineScope = rememberCoroutineScope()
    val scaledCache = remember(scalingConfig) {
        if (scalingConfig.isDefault) null else ReaderScaledBitmapCache(coroutineScope)
    }
    DisposableEffect(scaledCache) {
        onDispose { scaledCache?.clear() }
    }
    val scaledCacheRevisionState = scaledCache?.revision?.collectAsState()
    var flingJob by remember { mutableStateOf<Job?>(null) }
    val density = LocalDensity.current
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .tileDrawBridge(tileStore)
            .animatedDrawBridge(animatedBridge)
            .onSizeChanged { size ->
                viewportWidth = size.width.toFloat()
                viewportHeight = size.height.toFloat()
                scrollState.maxScrollY = (scene.totalSceneHeight - viewportHeight).coerceAtLeast(0f)
            }
            .pointerInput(scene, scrollState) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                    val wasFlinging = scrollState.isFlinging || flingJob?.isActive == true
                    flingJob?.cancel()
                    scrollState.isFlinging = false
                    if (wasFlinging) {
                        latestOnMotionChanged(ViewportMotion.Idle)
                        down.consume()
                    }

                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var lastPointerY = down.position.y
                    var lastUptimeMillis = down.uptimeMillis
                    var dragStarted = false
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.changes.any { it.isConsumed } && !dragStarted) {
                            break
                        }
                        val change = event.changes.firstOrNull { it.pressed } ?: break
                        velocityTracker.addPosition(change.uptimeMillis, change.position)

                        val currentPointerY = change.position.y
                        val currentPointerX = change.position.x
                        val deltaY = lastPointerY - currentPointerY
                        lastPointerY = currentPointerY

                        val currentUptimeMillis = change.uptimeMillis
                        val dtMillis = (currentUptimeMillis - lastUptimeMillis).coerceAtLeast(1L)
                        lastUptimeMillis = currentUptimeMillis

                        if (!dragStarted) {
                            val totalDisplacementY = kotlin.math.abs(down.position.y - currentPointerY)
                            val totalDisplacementX = kotlin.math.abs(down.position.x - currentPointerX)
                            if (totalDisplacementY > touchSlop || totalDisplacementX > touchSlop) {
                                dragStarted = true
                                scrollState.isDragging = true
                                latestOnMotionChanged(
                                    ViewportMotion(
                                        isDragging = true,
                                        timestampNanos = change.uptimeMillis * 1_000_000L,
                                    ),
                                )
                            }
                        }

                        if (dragStarted) {
                            change.consume()
                            val instantVelocityY = (deltaY * 1000f) / dtMillis

                            val maxScroll = (scene.totalSceneHeight - viewportHeight).coerceAtLeast(0f)
                            scrollState.maxScrollY = maxScroll

                            val desiredScroll = scrollState.scrollY + deltaY
                            val newScroll = desiredScroll.coerceIn(0f, maxScroll)
                            val overscrollDelta = desiredScroll - newScroll
                            if (overscrollDelta != 0f) {
                                latestOnOverScroll?.invoke(overscrollDelta)
                            }

                            val motion = ViewportMotion(
                                velocityX = 0f,
                                velocityY = instantVelocityY,
                                isDragging = true,
                                timestampNanos = change.uptimeMillis * 1_000_000L,
                            )
                            scrollState.snapTo(newScroll)
                            latestOnMotionChanged(motion)
                            latestOnScrollProgressChanged(newScroll, maxScroll)
                        }
                    } while (event.changes.any { it.pressed })

                    latestOnReleaseOverScroll?.invoke()

                    if (dragStarted) {
                        scrollState.isDragging = false
                        val velocity = velocityTracker.calculateVelocity()
                        val initialVelocityY = -velocity.y

                        if (kotlin.math.abs(initialVelocityY) > 100f) {
                            scrollState.isFlinging = true
                            latestOnMotionChanged(
                                ViewportMotion(
                                    velocityX = 0f,
                                    velocityY = initialVelocityY,
                                    isDragging = false,
                                    timestampNanos = System.nanoTime(),
                                ),
                            )
                            flingJob = coroutineScope.launch {
                                try {
                                    val animState = AnimationState(
                                        initialValue = scrollState.scrollY,
                                        initialVelocity = initialVelocityY,
                                    )
                                    var lastAnimatedY = scrollState.scrollY
                                    animState.animateDecay(decaySpec) {
                                        val frameDelta = value - lastAnimatedY
                                        lastAnimatedY = value
                                        val maxScroll = (scene.totalSceneHeight - viewportHeight).coerceAtLeast(0f)
                                        scrollState.maxScrollY = maxScroll
                                        val clamped = (scrollState.scrollY + frameDelta).coerceIn(0f, maxScroll)
                                        val motion = ViewportMotion(
                                            velocityX = 0f,
                                            velocityY = this.velocity,
                                            isDragging = false,
                                            timestampNanos = System.nanoTime(),
                                        )
                                        scrollState.snapTo(clamped)
                                        latestOnMotionChanged(motion)
                                        latestOnScrollProgressChanged(clamped, maxScroll)
                                        if (clamped <= 0f || clamped >= maxScroll) {
                                            cancelAnimation()
                                        }
                                    }
                                } catch (_: CancellationException) {
                                    // Fling was interrupted by a new touch down
                                } finally {
                                    scrollState.isFlinging = false
                                    latestOnMotionChanged(ViewportMotion.Idle)
                                }
                            }
                        } else {
                            latestOnMotionChanged(ViewportMotion.Idle)
                        }
                    } else {
                        scrollState.isDragging = false
                        latestOnMotionChanged(ViewportMotion.Idle)
                    }
                }
            }
            .drawWithContent {
                scaledCache?.beginDraw()
                // DRAW PHASE: Read scrollState.scrollY and scaledCacheRevisionState here.
                // Modifying either schedules a redraw without triggering Composition or Layout!
                @Suppress("UNUSED_EXPRESSION")
                scaledCacheRevisionState?.value
                val currentY = scrollState.scrollY
                val vWidth = size.width
                val vHeight = size.height

                if (vWidth > 0f && vHeight > 0f) {
                    val horizontalOffset = ((vWidth - scene.availableWidth) / 2f).coerceAtLeast(0f)
                    val viewport = ReaderViewport(
                        bounds = FloatRect.fromLtwh(0f, currentY, scene.availableWidth.toFloat(), vHeight),
                    )
                    val frame = scene.resolve(viewport)
                    val seamPolicy = PageSeamPolicy.forScene(scene.pageSpacingPx, isVertical = true)
                    drawFrameNodes(
                        frame = frame,
                        viewportScrollX = 0f,
                        viewportScrollY = currentY,
                        horizontalOffset = horizontalOffset,
                        seamPolicy = seamPolicy,
                        placeholderColor = placeholderColor,
                        imageColorFilter = imageColorFilter,
                        assetProvider = assetProvider,
                        readerAssetProvider = readerAssetProvider,
                        animatedBridge = animatedBridge,
                        scalingConfig = scalingConfig,
                        scaledCache = scaledCache,
                        isInteracting = scrollState.isDragging || scrollState.isFlinging || isZoomInteracting,
                        canvasScale = canvasScale,
                    )
                }

                drawContent()
            },
    ) {
        content()
    }
}

/**
 * Pure 2D drawing function rendering visible scene nodes onto the DrawScope canvas.
 */
internal fun DrawScope.drawFrameNodes(
    frame: org.skepsun.kototoro.reader.core.ReaderFrame,
    viewportScrollX: Float = 0f,
    viewportScrollY: Float = 0f,
    horizontalOffset: Float = 0f,
    verticalOffset: Float = 0f,
    seamPolicy: PageSeamPolicy = PageSeamPolicy.VerticalContinuous,
    placeholderColor: Color,
    imageColorFilter: ColorFilter? = null,
    assetProvider: (PageId) -> ImageBitmap? = { null },
    readerAssetProvider: ((PageId) -> ReaderImageAsset?)? = null,
    animatedBridge: AnimatedDrawBridge? = null,
    screenPositionProvider: ((VisibleNode) -> Offset)? = null,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    scaledCache: ReaderScaledBitmapCache? = null,
    isInteracting: Boolean = false,
    canvasScale: Float = 1f,
) {
    val visiblePageIds = HashSet<PageId>(frame.visibleNodes.size)
    for (node in frame.visibleNodes) {
        visiblePageIds.add(node.pageId)
    }
    if (animatedBridge?.autoUpdateVisiblePages != false) {
        animatedBridge?.updateVisiblePages(visiblePageIds)
    }

    for (node in frame.visibleNodes) {
        val customPos = screenPositionProvider?.invoke(node)
        val screenTop = customPos?.y ?: (node.sceneBounds.top - viewportScrollY + verticalOffset)
        val screenLeft = customPos?.x ?: (node.sceneBounds.left - viewportScrollX + horizontalOffset)
        val nodeWidth = node.sceneBounds.width
        val nodeHeight = node.sceneBounds.height

        val topInt = screenTop.roundToInt()
        val bottomInt = (screenTop + nodeHeight).roundToInt()
        // PageSeamPolicy eliminates GPU bilinear rasterization hairline cracks between adjacent slices
        val heightInt = (bottomInt - topInt + seamPolicy.overlapY).coerceAtLeast(1)

        val leftInt = screenLeft.roundToInt()
        val rightInt = (screenLeft + nodeWidth).roundToInt()
        val widthInt = (rightInt - leftInt + seamPolicy.overlapX).coerceAtLeast(1)

        val asset = readerAssetProvider?.invoke(node.pageId)
        if (asset is ReaderImageAsset.Tiled) {
            drawTiledPage(
                asset = asset,
                node = node,
                screenLeft = screenLeft,
                screenTop = screenTop,
                nodeWidth = nodeWidth,
                nodeHeight = nodeHeight,
                leftInt = leftInt,
                topInt = topInt,
                widthInt = widthInt,
                heightInt = heightInt,
                imageColorFilter = imageColorFilter,
                placeholderColor = placeholderColor,
                scalingConfig = scalingConfig,
                scaledCache = scaledCache,
                isInteracting = isInteracting,
                canvasScale = canvasScale,
            )
            continue
        }

        if (asset is ReaderImageAsset.Animated) {
            animatedBridge?.register(node.pageId, asset.drawable)
            drawIntoCanvas { canvas ->
                asset.drawable.setBounds(leftInt, topInt, rightInt, bottomInt)
                asset.drawable.draw(canvas.nativeCanvas)
            }
            continue
        }

        animatedBridge?.unregister(node.pageId)

        val authoritativeBitmap: ImageBitmap? = when (asset) {
            is ReaderImageAsset.ComposeImage -> asset.imageBitmap
            is ReaderImageAsset.AndroidBitmap -> asset.bitmap.asImageBitmap()
            else -> assetProvider(node.pageId)
        }

        val previewBitmap: ImageBitmap? = if (asset is ReaderImageAsset.Preview) {
            asset.imageBitmap
        } else null

        val resolvedBitmap = authoritativeBitmap ?: previewBitmap

        if (resolvedBitmap != null) {
            // Actual image loaded: draw seamlessly without any borders, dividers, or text overlays
            drawScaledReaderImage(
                image = resolvedBitmap,
                dstOffset = IntOffset(leftInt, topInt),
                dstSize = IntSize(widthInt, heightInt),
                colorFilter = imageColorFilter,
                scalingConfig = if (authoritativeBitmap != null) scalingConfig else ReaderScalingConfig.Default,
                scaledCache = if (authoritativeBitmap != null) scaledCache else null,
                isInteracting = isInteracting,
                canvasScale = canvasScale,
                defaultFilterQuality = if (authoritativeBitmap != null) FilterQuality.Medium else FilterQuality.Low,
            )
        } else {
            drawPlaceholder(
                screenLeft = screenLeft,
                screenTop = screenTop,
                nodeWidth = nodeWidth,
                nodeHeight = nodeHeight,
                placeholderColor = placeholderColor,
            )
        }
    }
}

/**
 * Backward-compatible 1D overload for vertical scenes.
 */
internal fun DrawScope.drawFrameNodes(
    frame: org.skepsun.kototoro.reader.core.ReaderFrame,
    viewportScrollY: Float,
    horizontalOffset: Float = 0f,
    placeholderColor: Color,
    imageColorFilter: ColorFilter? = null,
    assetProvider: (PageId) -> ImageBitmap? = { null },
    readerAssetProvider: ((PageId) -> ReaderImageAsset?)? = null,
    animatedBridge: AnimatedDrawBridge? = null,
) = drawFrameNodes(
    frame = frame,
    viewportScrollX = 0f,
    viewportScrollY = viewportScrollY,
    horizontalOffset = horizontalOffset,
    seamPolicy = PageSeamPolicy.VerticalContinuous,
    placeholderColor = placeholderColor,
    imageColorFilter = imageColorFilter,
    assetProvider = assetProvider,
    readerAssetProvider = readerAssetProvider,
    animatedBridge = animatedBridge,
)

/**
 * Logical page areas this layer can already paint for [node] right now.
 *
 * Used to keep the base layer from uploading tiles that a resident target tile paints over. The
 * comparison is by logical rectangle rather than tile key, because the two layers carry different
 * sample sizes in their keys while covering the same page area.
 */
private fun residentLatticeRects(
    layer: ReaderImageAsset.TileLayer,
    node: VisibleNode,
    tileStore: TileStore,
): Set<IntRect> {
    val grid = layer.grid
    if (grid.pageSize.width <= 0 || grid.pageSize.height <= 0) return emptySet()
    if (node.sceneBounds.width <= 0f || node.sceneBounds.height <= 0f) return emptySet()
    val scaleX = grid.pageSize.width.toFloat() / node.sceneBounds.width
    val scaleY = grid.pageSize.height.toFloat() / node.sceneBounds.height
    val visibleLogical = IntRect(
        left = ((node.visibleRegion.left - node.sceneBounds.left) * scaleX).toInt()
            .coerceIn(0, grid.pageSize.width),
        top = ((node.visibleRegion.top - node.sceneBounds.top) * scaleY).toInt()
            .coerceIn(0, grid.pageSize.height),
        right = ceil((node.visibleRegion.right - node.sceneBounds.left) * scaleX).toInt()
            .coerceIn(0, grid.pageSize.width),
        bottom = ceil((node.visibleRegion.bottom - node.sceneBounds.top) * scaleY).toInt()
            .coerceIn(0, grid.pageSize.height),
    )
    return grid.tilesIntersecting(visibleLogical)
        .filter { tileStore.tile(it.key) != null }
        .mapTo(HashSet()) { it.logicalRect }
}

/**
 * Draws a tiled page consisting of a base layer and an optional progressive target LOD layer.
 */
private fun DrawScope.drawTileLayer(
    layer: ReaderImageAsset.TileLayer,
    node: VisibleNode,
    screenLeft: Float,
    screenTop: Float,
    nodeWidth: Float,
    nodeHeight: Float,
    leftInt: Int,
    topInt: Int,
    widthInt: Int,
    heightInt: Int,
    imageColorFilter: ColorFilter?,
    tileStore: TileStore,
    drawOverview: Boolean,
    skipLogicalRects: Set<IntRect> = emptySet(),
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    scaledCache: ReaderScaledBitmapCache? = null,
    isInteracting: Boolean = false,
    canvasScale: Float = 1f,
): Boolean {
    val grid = layer.grid
    val orientation = grid.geometry.orientationDegrees
    var hasRenderedAnyContent = false

    if (drawOverview) {
        val overviewTile = layer.overviewKey?.let { tileStore.tile(it) }
        val overviewBmp = (overviewTile?.payload as? Bitmap)?.asImageBitmap()
        if (overviewBmp != null) {
            hasRenderedAnyContent = true
            drawBitmapTransformed(
                image = overviewBmp,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(overviewBmp.width, overviewBmp.height),
                dstOffset = IntOffset(leftInt, topInt),
                dstSize = IntSize(widthInt, heightInt),
                orientationDegrees = orientation,
                colorFilter = imageColorFilter,
            )
        }
    }

    if (grid.pageSize.width > 0 && grid.pageSize.height > 0 && node.sceneBounds.width > 0f && node.sceneBounds.height > 0f) {
        val scaleX = grid.pageSize.width.toFloat() / node.sceneBounds.width
        val scaleY = grid.pageSize.height.toFloat() / node.sceneBounds.height

        val visRelLeft = (node.visibleRegion.left - node.sceneBounds.left) * scaleX
        val visRelTop = (node.visibleRegion.top - node.sceneBounds.top) * scaleY
        val visRelRight = (node.visibleRegion.right - node.sceneBounds.left) * scaleX
        val visRelBottom = (node.visibleRegion.bottom - node.sceneBounds.top) * scaleY

        val visibleLogical = IntRect(
            left = visRelLeft.toInt().coerceIn(0, grid.pageSize.width),
            top = visRelTop.toInt().coerceIn(0, grid.pageSize.height),
            right = ceil(visRelRight).toInt().coerceIn(0, grid.pageSize.width),
            bottom = ceil(visRelBottom).toInt().coerceIn(0, grid.pageSize.height),
        )

        val intersectingSpecs = grid.tilesIntersecting(visibleLogical)
        val splitOriginX = when (grid.split) {
            TileSplit.NONE -> 0
            TileSplit.LEFT -> 0
            TileSplit.RIGHT -> grid.contentLogicalSize.width - grid.pageSize.width
        }

        val toScreenX = nodeWidth / grid.pageSize.width.toFloat()
        val toScreenY = nodeHeight / grid.pageSize.height.toFloat()

        var drawnTiles = 0
        var drawnTileBytes = 0L
        for (spec in intersectingSpecs) {
            if (spec.logicalRect in skipLogicalRects) continue
            val resident = tileStore.tile(spec.key) ?: continue
            val tileBitmap = (resident.payload as? Bitmap)?.asImageBitmap() ?: continue
            hasRenderedAnyContent = true
            drawnTiles++
            drawnTileBytes += (resident.payload as? Bitmap)?.allocationByteCount?.toLong() ?: 0L

            val params = TiledPageDrawMath.computeTileDrawParams(
                grid = grid,
                spec = spec,
                tileBitmapWidth = tileBitmap.width,
                tileBitmapHeight = tileBitmap.height,
                splitOriginX = splitOriginX,
                screenLeft = screenLeft,
                screenTop = screenTop,
                toScreenX = toScreenX,
                toScreenY = toScreenY,
            ) ?: continue

            drawBitmapTransformed(
                image = tileBitmap,
                srcOffset = params.srcOffset,
                srcSize = params.srcSize,
                sampleOffset = params.sampleOffset,
                sampleSize = params.sampleSize,
                srcOriginX = params.srcOriginX,
                srcOriginY = params.srcOriginY,
                srcSpanWidth = params.srcSpanWidth,
                srcSpanHeight = params.srcSpanHeight,
                dstOffset = params.dstOffset,
                dstSize = params.dstSize,
                orientationDegrees = orientation,
                colorFilter = imageColorFilter,
                scalingConfig = scalingConfig,
                scaledCache = scaledCache,
                isInteracting = isInteracting,
                canvasScale = canvasScale,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()) {
            // What one layer costs the frame thread: bitmaps drawn here are the ones the GPU has to
            // have as textures, so this separates upload pressure from decode-thread pressure.
            Trace.setCounter("Reader.DrawnTilesPerLayer", drawnTiles.toLong())
            Trace.setCounter("Reader.DrawnTileBytesPerLayer", drawnTileBytes)
        }
    }

    return hasRenderedAnyContent
}

private fun DrawScope.drawTiledPage(
    asset: ReaderImageAsset.Tiled,
    node: VisibleNode,
    screenLeft: Float,
    screenTop: Float,
    nodeWidth: Float,
    nodeHeight: Float,
    leftInt: Int,
    topInt: Int,
    widthInt: Int,
    heightInt: Int,
    imageColorFilter: ColorFilter?,
    placeholderColor: Color,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    scaledCache: ReaderScaledBitmapCache? = null,
    isInteracting: Boolean = false,
    canvasScale: Float = 1f,
) {
    val renderedBase = drawTileLayer(
        layer = asset.base,
        node = node,
        screenLeft = screenLeft,
        screenTop = screenTop,
        nodeWidth = nodeWidth,
        nodeHeight = nodeHeight,
        leftInt = leftInt,
        topInt = topInt,
        widthInt = widthInt,
        heightInt = heightInt,
        imageColorFilter = imageColorFilter,
        tileStore = asset.tileStore,
        drawOverview = true,
        // Computed before drawing: the base layer is painted first (its overview has to sit under
        // everything), so what the target will cover has to be known up front.
        skipLogicalRects = asset.target
            ?.let { residentLatticeRects(it, node, asset.tileStore) }
            ?: emptySet(),
        scalingConfig = scalingConfig,
        scaledCache = scaledCache,
        isInteracting = isInteracting,
        canvasScale = canvasScale,
    )

    val renderedTarget = asset.target?.let { target ->
        drawTileLayer(
            layer = target,
            node = node,
            screenLeft = screenLeft,
            screenTop = screenTop,
            nodeWidth = nodeWidth,
            nodeHeight = nodeHeight,
            leftInt = leftInt,
            topInt = topInt,
            widthInt = widthInt,
            heightInt = heightInt,
            imageColorFilter = imageColorFilter,
            tileStore = asset.tileStore,
            drawOverview = false,
            scalingConfig = scalingConfig,
            scaledCache = scaledCache,
            isInteracting = isInteracting,
            canvasScale = canvasScale,
        )
    } ?: false

    // Fallback placeholder if neither overview nor any tiles were ready
    if (!renderedBase && !renderedTarget) {
        drawPlaceholder(
            screenLeft = screenLeft,
            screenTop = screenTop,
            nodeWidth = nodeWidth,
            nodeHeight = nodeHeight,
            placeholderColor = placeholderColor,
        )
    }
}

private fun DrawScope.drawBitmapTransformed(
    image: ImageBitmap,
    srcOffset: IntOffset,
    srcSize: IntSize,
    dstOffset: IntOffset,
    dstSize: IntSize,
    orientationDegrees: Int,
    colorFilter: ColorFilter?,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    scaledCache: ReaderScaledBitmapCache? = null,
    isInteracting: Boolean = false,
    canvasScale: Float = 1f,
    sampleOffset: IntOffset = srcOffset,
    sampleSize: IntSize = srcSize,
    srcOriginX: Float = srcOffset.x.toFloat(),
    srcOriginY: Float = srcOffset.y.toFloat(),
    srcSpanWidth: Float = srcSize.width.toFloat(),
    srcSpanHeight: Float = srcSize.height.toFloat(),
) {
    if (orientationDegrees == 0) {
        drawScaledReaderImage(
            image = image,
            srcOffset = srcOffset,
            srcSize = srcSize,
            dstOffset = dstOffset,
            dstSize = dstSize,
            colorFilter = colorFilter,
            scalingConfig = scalingConfig,
            scaledCache = scaledCache,
            isInteracting = isInteracting,
            canvasScale = canvasScale,
            sampleOffset = sampleOffset,
            sampleSize = sampleSize,
            srcOriginX = srcOriginX,
            srcOriginY = srcOriginY,
            srcSpanWidth = srcSpanWidth,
            srcSpanHeight = srcSpanHeight,
        )
    } else {
        val centerX = dstOffset.x + dstSize.width / 2f
        val centerY = dstOffset.y + dstSize.height / 2f
        withTransform({
            rotate(orientationDegrees.toFloat(), pivot = Offset(centerX, centerY))
        }) {
            drawScaledReaderImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = dstOffset,
                dstSize = dstSize,
                colorFilter = colorFilter,
                scalingConfig = scalingConfig,
                scaledCache = scaledCache,
                isInteracting = isInteracting,
                canvasScale = canvasScale,
                sampleOffset = sampleOffset,
                sampleSize = sampleSize,
                srcOriginX = srcOriginX,
                srcOriginY = srcOriginY,
                srcSpanWidth = srcSpanWidth,
                srcSpanHeight = srcSpanHeight,
            )
        }
    }
}

/**
 * A page with nothing drawable yet is painted with the reader background, like the legacy reader:
 * the loading indicator is a Compose overlay placed by [resolvePlaceholderIndicatorCenters].
 */
private fun DrawScope.drawPlaceholder(
    screenLeft: Float,
    screenTop: Float,
    nodeWidth: Float,
    nodeHeight: Float,
    placeholderColor: Color,
) {
    drawRect(
        color = placeholderColor,
        topLeft = Offset(screenLeft, screenTop),
        size = Size(nodeWidth, nodeHeight),
    )
}

internal object TiledPageDrawMath {
    data class TileDrawParams(
        val srcOffset: IntOffset,
        val srcSize: IntSize,
        val dstOffset: IntOffset,
        val dstSize: IntSize,
        val sampleOffset: IntOffset = srcOffset,
        val sampleSize: IntSize = srcSize,
        val srcOriginX: Float = srcOffset.x.toFloat(),
        val srcOriginY: Float = srcOffset.y.toFloat(),
        val srcSpanWidth: Float = srcSize.width.toFloat(),
        val srcSpanHeight: Float = srcSize.height.toFloat(),
    )

    fun computeTileDrawParams(
        grid: TileGrid,
        spec: org.skepsun.kototoro.reader.image.TileSpec,
        tileBitmapWidth: Int,
        tileBitmapHeight: Int,
        splitOriginX: Int,
        screenLeft: Float,
        screenTop: Float,
        toScreenX: Float,
        toScreenY: Float,
    ): TileDrawParams? {
        val contentLogical = spec.logicalRect.translate(splitOriginX, 0)
        val encodedContent = grid.geometry.mapLogicalToEncodedRegion(contentLogical)

        val rawSrcLeft = (encodedContent.left - spec.decodeRegion.left).coerceAtLeast(0)
        val rawSrcTop = (encodedContent.top - spec.decodeRegion.top).coerceAtLeast(0)
        val rawSrcWidth = encodedContent.width
        val rawSrcHeight = encodedContent.height

        val sampleSize = spec.sampleSize.coerceAtLeast(1)
        val srcX = rawSrcLeft / sampleSize
        val srcY = rawSrcTop / sampleSize
        val srcW = (rawSrcWidth / sampleSize).coerceAtMost(tileBitmapWidth - srcX)
        val srcH = (rawSrcHeight / sampleSize).coerceAtMost(tileBitmapHeight - srcY)

        if (srcW <= 0 || srcH <= 0) return null

        // Expose decoded seam-padding pixels across internal tile boundaries while clamping
        // strictly to real page, trim-margin, and double-page split edges.
        val validPageEncoded = grid.geometry.mapLogicalToEncodedRegion(
            IntRect.fromLtwh(splitOriginX, 0, grid.pageSize.width, grid.pageSize.height),
        )
        val validEncodedLeft = maxOf(spec.decodeRegion.left, validPageEncoded.left)
        val validEncodedTop = maxOf(spec.decodeRegion.top, validPageEncoded.top)
        val validEncodedRight = minOf(spec.decodeRegion.right, validPageEncoded.right)
        val validEncodedBottom = minOf(spec.decodeRegion.bottom, validPageEncoded.bottom)

        val sampleLeft = ((validEncodedLeft - spec.decodeRegion.left) / sampleSize).coerceIn(0, srcX)
        val sampleTop = ((validEncodedTop - spec.decodeRegion.top) / sampleSize).coerceIn(0, srcY)
        val sampleRight = ((validEncodedRight - spec.decodeRegion.left) / sampleSize)
            .coerceIn(srcX + srcW, tileBitmapWidth)
        val sampleBottom = ((validEncodedBottom - spec.decodeRegion.top) / sampleSize)
            .coerceIn(srcY + srcH, tileBitmapHeight)

        val tileScreenLeft = screenLeft + spec.logicalRect.left * toScreenX
        val tileScreenTop = screenTop + spec.logicalRect.top * toScreenY
        val tileScreenWidth = spec.logicalRect.width * toScreenX
        val tileScreenHeight = spec.logicalRect.height * toScreenY

        val dstLeft = tileScreenLeft.roundToInt()
        val dstTop = tileScreenTop.roundToInt()
        val dstRight = (tileScreenLeft + tileScreenWidth).roundToInt()
        val dstBottom = (tileScreenTop + tileScreenHeight).roundToInt()
        val dstW = (dstRight - dstLeft).coerceAtLeast(1)
        val dstH = (dstBottom - dstTop).coerceAtLeast(1)
        val resolvedDstRight = dstLeft + dstW
        val resolvedDstBottom = dstTop + dstH

        // Carry the exact continuous page-to-screen transform onto the tile's integer destination
        // box so adjacent tiles evaluate the same subpixel source coordinates across odd-width or
        // fractionally panned boundaries instead of rescaling each tile independently.
        val safeToScreenX = toScreenX.takeIf { it.isFinite() && it > 0f } ?: 1f
        val safeToScreenY = toScreenY.takeIf { it.isFinite() && it > 0f } ?: 1f
        val adjLogLeft = contentLogical.left + (dstLeft - tileScreenLeft) / safeToScreenX
        val adjLogRight = contentLogical.right + (resolvedDstRight - (tileScreenLeft + tileScreenWidth)) / safeToScreenX
        val adjLogTop = contentLogical.top + (dstTop - tileScreenTop) / safeToScreenY
        val adjLogBottom = contentLogical.bottom + (resolvedDstBottom - (tileScreenTop + tileScreenHeight)) / safeToScreenY

        val geom = grid.geometry
        val logW = geom.logicalSize.width.toFloat()
        val logH = geom.logicalSize.height.toFloat()
        val encLeft: Float
        val encTop: Float
        val encRight: Float
        val encBottom: Float
        when (geom.orientationDegrees) {
            90 -> {
                encLeft = geom.contentRect.left + adjLogTop
                encRight = geom.contentRect.left + adjLogBottom
                encTop = geom.contentRect.top + (logW - adjLogRight)
                encBottom = geom.contentRect.top + (logW - adjLogLeft)
            }
            180 -> {
                encLeft = geom.contentRect.left + (logW - adjLogRight)
                encRight = geom.contentRect.left + (logW - adjLogLeft)
                encTop = geom.contentRect.top + (logH - adjLogBottom)
                encBottom = geom.contentRect.top + (logH - adjLogTop)
            }
            270 -> {
                encLeft = geom.contentRect.left + (logH - adjLogBottom)
                encRight = geom.contentRect.left + (logH - adjLogTop)
                encTop = geom.contentRect.top + adjLogLeft
                encBottom = geom.contentRect.top + adjLogRight
            }
            else -> {
                encLeft = geom.contentRect.left + adjLogLeft
                encRight = geom.contentRect.left + adjLogRight
                encTop = geom.contentRect.top + adjLogTop
                encBottom = geom.contentRect.top + adjLogBottom
            }
        }
        val invSample = 1f / sampleSize.toFloat()
        val srcOriginX = (encLeft - spec.decodeRegion.left) * invSample
        val srcOriginY = (encTop - spec.decodeRegion.top) * invSample
        val srcSpanWidth = ((encRight - encLeft) * invSample).coerceAtLeast(1e-4f)
        val srcSpanHeight = ((encBottom - encTop) * invSample).coerceAtLeast(1e-4f)

        return TileDrawParams(
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstW, dstH),
            sampleOffset = IntOffset(sampleLeft, sampleTop),
            sampleSize = IntSize(
                (sampleRight - sampleLeft).coerceAtLeast(srcW),
                (sampleBottom - sampleTop).coerceAtLeast(srcH),
            ),
            srcOriginX = srcOriginX,
            srcOriginY = srcOriginY,
            srcSpanWidth = srcSpanWidth,
            srcSpanHeight = srcSpanHeight,
        )
    }
}
