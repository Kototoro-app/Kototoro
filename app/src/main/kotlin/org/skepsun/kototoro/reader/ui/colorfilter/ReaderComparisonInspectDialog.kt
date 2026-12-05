package org.skepsun.kototoro.reader.ui.colorfilter

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.ImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size as CoilSize
import com.kyant.shapes.Capsule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.skepsun.kototoro.R
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.reader.image.ReaderScaledBitmapCache
import org.skepsun.kototoro.reader.image.ReaderScalingConfig
import org.skepsun.kototoro.reader.image.drawScaledReaderImage
import org.skepsun.kototoro.reader.ui.compose.toComposeColorFilter
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen synchronized pan/zoom inspection view with a native `1:1` physical-pixel toggle and
 * vertical Original / Result wipe divider.
 *
 * Loads the inspected page at [CoilSize.ORIGINAL] for sources within Coil's bitmap limit, and
 * opens a bounded `inSampleSize = 1` [ReaderInspectRegionSession] overlay for larger (>4096 px)
 * sources so true native pixels are rendered without full-strip OOM allocations. Never certifies a
 * downsampled preview or an unverified painter intrinsic size as `1:1`.
 */
@Composable
internal fun ReaderComparisonInspectDialog(
    originalModel: Any?,
    processedModel: Any?,
    fallbackOriginalPainter: Painter,
    fallbackProcessedPainter: Painter,
    fallbackProcessedBitmap: ImageBitmap? = null,
    authoritativeSourceSize: IntSize?,
    imageLoader: ImageLoader,
    colorFilter: ReaderColorFilter?,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    initialSplitFraction: Float,
    onSplitFractionChanged: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val effectiveProcessedModel = processedModel ?: originalModel
    val reuseSameNativePainter = originalModel != null && effectiveProcessedModel == originalModel

    val nativeOriginalRequest = remember(context, originalModel) {
        originalModel?.let { model ->
            ImageRequest.Builder(context)
                .data(model)
                .size(CoilSize.ORIGINAL)
                .precision(Precision.EXACT)
                // Full-size inspect bitmaps must not evict the reader's page bitmaps from memory cache.
                .memoryCachePolicy(CachePolicy.DISABLED)
                .build()
        }
    }
    val nativeProcessedRequest = remember(context, effectiveProcessedModel, reuseSameNativePainter) {
        if (reuseSameNativePainter) {
            null
        } else {
            effectiveProcessedModel?.let { model ->
                ImageRequest.Builder(context)
                    .data(model)
                    .size(CoilSize.ORIGINAL)
                    .precision(Precision.EXACT)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build()
            }
        }
    }

    val nativeOriginalPainter = rememberAsyncImagePainter(
        model = nativeOriginalRequest,
        imageLoader = imageLoader,
    )
    val nativeProcessedPainter = if (reuseSameNativePainter) {
        nativeOriginalPainter
    } else {
        rememberAsyncImagePainter(
            model = nativeProcessedRequest,
            imageLoader = imageLoader,
        )
    }

    val nativeOriginalState by nativeOriginalPainter.state.collectAsState()
    val nativeProcessedState by nativeProcessedPainter.state.collectAsState()
    val activeOriginalPainter: Painter = if (nativeOriginalState is AsyncImagePainter.State.Success) {
        nativeOriginalPainter
    } else {
        fallbackOriginalPainter
    }
    val activeProcessedPainter: Painter = if (reuseSameNativePainter) {
        activeOriginalPainter
    } else if (nativeProcessedState is AsyncImagePainter.State.Success) {
        nativeProcessedPainter
    } else {
        fallbackProcessedPainter
    }
    val activeProcessedBitmap = remember(
        scalingConfig.isDefault,
        reuseSameNativePainter,
        nativeOriginalState,
        nativeProcessedState,
        fallbackProcessedBitmap,
    ) {
        if (scalingConfig.isDefault) {
            null
        } else {
            val state = if (reuseSameNativePainter) nativeOriginalState else nativeProcessedState
            state.extractImageBitmap() ?: fallbackProcessedBitmap
        }
    }

    var probedOriginalSize by remember(originalModel) { mutableStateOf<IntSize?>(null) }
    var probedProcessedSize by remember(effectiveProcessedModel, reuseSameNativePainter) {
        mutableStateOf<IntSize?>(null)
    }
    LaunchedEffect(context, originalModel, authoritativeSourceSize) {
        probedOriginalSize = if (authoritativeSourceSize != null &&
            authoritativeSourceSize.width > 0 &&
            authoritativeSourceSize.height > 0
        ) {
            authoritativeSourceSize
        } else {
            probeInspectModelBounds(context, originalModel)
        }
    }
    LaunchedEffect(context, effectiveProcessedModel, reuseSameNativePainter) {
        probedProcessedSize = if (reuseSameNativePainter) {
            null
        } else {
            probeInspectModelBounds(context, effectiveProcessedModel)
        }
    }

    // Trusted source dimensions come ONLY from authoritative metadata or an independent local/archive
    // header probe — never from the painter's own intrinsic size, which may already be downsampled.
    val trustedOriginalSourceSize: Size? = remember(authoritativeSourceSize, probedOriginalSize) {
        when {
            authoritativeSourceSize != null && authoritativeSourceSize.width > 0 && authoritativeSourceSize.height > 0 ->
                Size(authoritativeSourceSize.width.toFloat(), authoritativeSourceSize.height.toFloat())
            probedOriginalSize != null && probedOriginalSize!!.width > 0 && probedOriginalSize!!.height > 0 ->
                Size(probedOriginalSize!!.width.toFloat(), probedOriginalSize!!.height.toFloat())
            else -> null
        }
    }
    val trustedProcessedSourceSize: Size? = remember(reuseSameNativePainter, probedProcessedSize, trustedOriginalSourceSize) {
        if (reuseSameNativePainter) {
            trustedOriginalSourceSize
        } else if (probedProcessedSize != null && probedProcessedSize!!.width > 0 && probedProcessedSize!!.height > 0) {
            Size(probedProcessedSize!!.width.toFloat(), probedProcessedSize!!.height.toFloat())
        } else {
            null
        }
    }

    val isOriginalUnavailable = (originalModel == null || nativeOriginalState is AsyncImagePainter.State.Error) &&
        effectiveProcessedModel != null &&
        nativeProcessedState !is AsyncImagePainter.State.Error

    val resolvedDisplaySize = remember(
        isOriginalUnavailable,
        trustedOriginalSourceSize,
        trustedProcessedSourceSize,
        nativeOriginalState,
        nativeProcessedState,
        fallbackOriginalPainter.intrinsicSize,
        fallbackProcessedPainter.intrinsicSize,
    ) {
        when {
            !isOriginalUnavailable && trustedOriginalSourceSize != null -> trustedOriginalSourceSize
            !isOriginalUnavailable &&
                nativeOriginalState is AsyncImagePainter.State.Success &&
                nativeOriginalPainter.intrinsicSize != Size.Unspecified &&
                nativeOriginalPainter.intrinsicSize.width > 0f &&
                nativeOriginalPainter.intrinsicSize.height > 0f ->
                nativeOriginalPainter.intrinsicSize
            !isOriginalUnavailable &&
                fallbackOriginalPainter.intrinsicSize != Size.Unspecified &&
                fallbackOriginalPainter.intrinsicSize.width > 0f &&
                fallbackOriginalPainter.intrinsicSize.height > 0f ->
                fallbackOriginalPainter.intrinsicSize
            trustedProcessedSourceSize != null -> trustedProcessedSourceSize
            nativeProcessedState is AsyncImagePainter.State.Success &&
                nativeProcessedPainter.intrinsicSize != Size.Unspecified &&
                nativeProcessedPainter.intrinsicSize.width > 0f &&
                nativeProcessedPainter.intrinsicSize.height > 0f ->
                nativeProcessedPainter.intrinsicSize
            else -> fallbackProcessedPainter.intrinsicSize
        }
    }

    val originalHasFullNativeBitmap = !isOriginalUnavailable &&
        trustedOriginalSourceSize != null &&
        nativeOriginalState is AsyncImagePainter.State.Success &&
        matchesNativePixelSize(nativeOriginalPainter.intrinsicSize, trustedOriginalSourceSize)
    val processedHasFullNativeBitmap = if (reuseSameNativePainter) {
        originalHasFullNativeBitmap
    } else {
        trustedProcessedSourceSize != null &&
            nativeProcessedState is AsyncImagePainter.State.Success &&
            matchesNativePixelSize(nativeProcessedPainter.intrinsicSize, trustedProcessedSourceSize)
    }

    val needsOriginalRegionDecoder = !isOriginalUnavailable &&
        !originalHasFullNativeBitmap &&
        trustedOriginalSourceSize != null &&
        resolveInspectModelUri(originalModel) != null
    val needsProcessedRegionDecoder = !reuseSameNativePainter &&
        !processedHasFullNativeBitmap &&
        trustedProcessedSourceSize != null &&
        resolveInspectModelUri(effectiveProcessedModel) != null

    // Each session is owned by the effect that opened it: when the model or the need changes (or the
    // dialog leaves composition) the effect is cancelled and its finally block recycles the decoder.
    var originalRegionSession by remember { mutableStateOf<ReaderInspectRegionSession?>(null) }
    var processedRegionSession by remember { mutableStateOf<ReaderInspectRegionSession?>(null) }
    LaunchedEffect(context, originalModel, needsOriginalRegionDecoder) {
        if (!needsOriginalRegionDecoder) return@LaunchedEffect
        val opened = ReaderInspectRegionSession.open(context, originalModel) ?: return@LaunchedEffect
        originalRegionSession = opened
        try {
            awaitCancellation()
        } finally {
            if (originalRegionSession === opened) originalRegionSession = null
            opened.close()
        }
    }
    LaunchedEffect(context, effectiveProcessedModel, needsProcessedRegionDecoder) {
        if (!needsProcessedRegionDecoder) return@LaunchedEffect
        val opened = ReaderInspectRegionSession.open(context, effectiveProcessedModel) ?: return@LaunchedEffect
        processedRegionSession = opened
        try {
            awaitCancellation()
        } finally {
            if (processedRegionSession === opened) processedRegionSession = null
            opened.close()
        }
    }

    var visibleRegion by remember { mutableStateOf<InspectSourceRegion?>(null) }
    var originalNativeOverlay by remember(originalModel) { mutableStateOf<InspectNativeOverlay?>(null) }
    var processedNativeOverlay by remember(effectiveProcessedModel) { mutableStateOf<InspectNativeOverlay?>(null) }

    LaunchedEffect(
        visibleRegion,
        originalRegionSession,
        processedRegionSession,
        needsOriginalRegionDecoder,
        needsProcessedRegionDecoder,
        reuseSameNativePainter,
        resolvedDisplaySize,
    ) {
        val region = visibleRegion
        if (region == null || (!needsOriginalRegionDecoder && !needsProcessedRegionDecoder)) {
            originalNativeOverlay = null
            processedNativeOverlay = null
            return@LaunchedEffect
        }
        val decodedOrig = if (needsOriginalRegionDecoder) {
            val session = originalRegionSession
            if (session != null) {
                session.decodeNativeRegion(region)
                    ?.let { InspectNativeOverlay(it, region) }
            } else {
                null
            }
        } else {
            null
        }
        originalNativeOverlay = decodedOrig

        processedNativeOverlay = if (reuseSameNativePainter) {
            decodedOrig
        } else if (needsProcessedRegionDecoder) {
            val session = processedRegionSession
            val refW = resolvedDisplaySize.width.roundToInt()
            val refH = resolvedDisplaySize.height.roundToInt()
            if (session != null && refW > 0 && refH > 0) {
                val mappedRegion = mapRegionToTargetSource(region, refW, refH, session.orientedSize)
                if (mappedRegion != null) {
                    session.decodeNativeRegion(mappedRegion)
                        ?.let { InspectNativeOverlay(it, region) }
                } else {
                    null
                }
            } else {
                null
            }
        } else {
            null
        }
    }

    val originalNativeReady = isOriginalUnavailable ||
        originalHasFullNativeBitmap ||
        (originalNativeOverlay != null && originalNativeOverlay?.region == visibleRegion)
    val processedNativeReady = processedHasFullNativeBitmap ||
        (processedNativeOverlay != null && processedNativeOverlay?.region == visibleRegion)
    val isNativeResolutionLoaded = originalNativeReady && processedNativeReady

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ReaderComparisonInspectContent(
            originalPainter = activeOriginalPainter,
            processedPainter = activeProcessedPainter,
            processedBitmap = activeProcessedBitmap,
            sourceSize = resolvedDisplaySize,
            colorFilter = colorFilter,
            scalingConfig = scalingConfig,
            initialSplitFraction = initialSplitFraction,
            onSplitFractionChanged = onSplitFractionChanged,
            onDismiss = onDismiss,
            isOriginalUnavailable = isOriginalUnavailable,
            isNativeResolutionLoaded = isNativeResolutionLoaded,
            originalNativeOverlay = originalNativeOverlay,
            processedNativeOverlay = processedNativeOverlay,
            onDecodeRegionChanged = { visibleRegion = it },
        )
    }
}

private const val INSPECT_KEYBOARD_SPLIT_STEP = 0.05f

internal fun matchesNativePixelSize(decodedSize: Size, expectedSourceSize: Size): Boolean {
    if (decodedSize == Size.Unspecified || expectedSourceSize == Size.Unspecified) return false
    if (decodedSize.width <= 0f || decodedSize.height <= 0f ||
        expectedSourceSize.width <= 0f || expectedSourceSize.height <= 0f
    ) {
        return false
    }
    return abs(decodedSize.width - expectedSourceSize.width) <= 1.5f &&
        abs(decodedSize.height - expectedSourceSize.height) <= 1.5f
}

/**
 * Pure inspect surface accepting prepared [Painter]s and authoritative [sourceSize] so tests can
 * directly verify native `1:1` physical widths (< Fit and > Fit), 1px line clarity, and RTL wipe
 * registration.
 */
@Composable
internal fun ReaderComparisonInspectContent(
    originalPainter: Painter,
    processedPainter: Painter,
    sourceSize: Size,
    colorFilter: ReaderColorFilter?,
    initialSplitFraction: Float,
    onSplitFractionChanged: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isOriginalUnavailable: Boolean = false,
    processedBitmap: ImageBitmap? = null,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    isNativeResolutionLoaded: Boolean = true,
    originalNativeOverlay: InspectNativeOverlay? = null,
    processedNativeOverlay: InspectNativeOverlay? = null,
    onDecodeRegionChanged: (InspectSourceRegion?) -> Unit = {},
) {
    var splitFraction by remember { mutableFloatStateOf(initialSplitFraction.coerceIn(0f, 1f)) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isGestureActive by remember { mutableStateOf(false) }
    val composeColorFilter = remember(colorFilter) { colorFilter.toComposeColorFilter() }
    val inspectScope = rememberCoroutineScope()
    val scaledCache = remember(inspectScope, scalingConfig.isDefault) {
        if (scalingConfig.isDefault) null else ReaderScaledBitmapCache(inspectScope)
    }
    val scaledCacheRevisionState = scaledCache?.revision?.collectAsState()
    DisposableEffect(scaledCache) {
        onDispose { scaledCache?.clear() }
    }

    val fitRect = remember(viewportSize, sourceSize) {
        if (viewportSize.width > 0 && viewportSize.height > 0 &&
            sourceSize != Size.Unspecified &&
            sourceSize.width > 0f &&
            sourceSize.height > 0f
        ) {
            computeFitImageRect(
                viewportSize.width.toFloat(),
                viewportSize.height.toFloat(),
                sourceSize.width,
                sourceSize.height,
            )
        } else {
            FitImageRect(0f, 0f, viewportSize.width.toFloat(), viewportSize.height.toFloat())
        }
    }
    val nativeScale = remember(fitRect, sourceSize) {
        if (sourceSize != Size.Unspecified && sourceSize.width > 0f) {
            computeInspectNativeScale(sourceWidthPx = sourceSize.width, fitWidthPx = fitRect.width)
        } else {
            null
        }
    }
    val (minZoomScale, maxZoomScale) = remember(nativeScale) {
        computeInspectZoomBounds(nativeScale)
    }
    val reachableNativeScale = (nativeScale ?: 2f).coerceIn(minZoomScale, maxZoomScale)
    val isAtReachableTarget = isInspectAtNativeScale(zoomScale, reachableNativeScale)
    val isTrueNative = isInspectTrueNative(
        zoomScale = zoomScale,
        nativeScale = nativeScale,
        fitWidthPx = fitRect.width,
        sourceWidthPx = sourceSize.width,
        isNativeResolutionLoaded = isNativeResolutionLoaded,
    )

    val computedVisibleRegion = remember(viewportSize, fitRect, sourceSize, zoomScale, panOffset) {
        if (viewportSize.width > 0 && viewportSize.height > 0 &&
            sourceSize != Size.Unspecified &&
            sourceSize.width > 0f &&
            sourceSize.height > 0f
        ) {
            computeInspectVisibleSourceRegion(
                sourceWidthPx = sourceSize.width.roundToInt(),
                sourceHeightPx = sourceSize.height.roundToInt(),
                fitRect = fitRect,
                viewportWidthPx = viewportSize.width.toFloat(),
                viewportHeightPx = viewportSize.height.toFloat(),
                zoomScale = zoomScale,
                panOffsetX = panOffset.x,
                panOffsetY = panOffset.y,
            )
        } else {
            null
        }
    }
    val decodeRegion = resolveInspectDecodeRegion(
        visibleRegion = computedVisibleRegion,
        isGestureActive = isGestureActive,
        zoomScale = zoomScale,
        nativeScale = nativeScale,
    )
    LaunchedEffect(decodeRegion, isGestureActive) {
        if (decodeRegion != null) {
            // Only decode once the view has stayed still; every new pan/zoom step restarts the wait.
            delay(INSPECT_REGION_DECODE_SETTLE_MS)
        }
        onDecodeRegionChanged(decodeRegion)
    }
    val overlayFilterQuality = if (shouldUseNearestNeighbourForInspectOverlay(zoomScale, nativeScale)) {
        FilterQuality.None
    } else {
        FilterQuality.Medium
    }

    fun clampPan(offset: Offset, scale: Float): Offset {
        val (maxX, maxY) = computeInspectPanBounds(
            fitWidthPx = fitRect.width,
            fitHeightPx = fitRect.height,
            viewportWidthPx = viewportSize.width.toFloat(),
            viewportHeightPx = viewportSize.height.toFloat(),
            zoomScale = scale,
        )
        return Offset(
            offset.x.coerceIn(-maxX, maxX),
            offset.y.coerceIn(-maxY, maxY),
        )
    }

    LaunchedEffect(splitFraction) {
        onSplitFractionChanged(splitFraction)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewportSize = it }
            .testTag("reader-comparison-inspect-dialog"),
    ) {
        val splitX = (viewportSize.width * splitFraction).coerceIn(0f, viewportSize.width.toFloat())
        val density = LocalDensity.current
        val dividerDescription = stringResource(R.string.reader_comparison_divider_a11y)
        // Synchronized pan & zoom layer holding both Original and Result.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(viewportSize, minZoomScale, maxZoomScale, fitRect) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        try {
                            do {
                                val event = awaitPointerEvent()
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val (maxX, maxY) = computeInspectPanBounds(
                                    fitWidthPx = fitRect.width,
                                    fitHeightPx = fitRect.height,
                                    viewportWidthPx = viewportSize.width.toFloat(),
                                    viewportHeightPx = viewportSize.height.toFloat(),
                                    zoomScale = zoomScale,
                                )
                                val canPan = maxX > 0f || maxY > 0f
                                if (zoom != 1f || (canPan && pan != Offset.Zero)) {
                                    isGestureActive = true
                                    val nextScale = (zoomScale * zoom).coerceIn(minZoomScale, maxZoomScale)
                                    zoomScale = nextScale
                                    panOffset = clampPan(panOffset + pan, nextScale)
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isGestureActive = false
                        }
                    }
                },
        ) {
            val transformModifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panOffset.x
                    translationY = panOffset.y
                }
            if (isOriginalUnavailable) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            clipRect(right = splitX) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .background(Color(0xFF141414))
                        .testTag("reader-comparison-inspect-original"),
                ) {
                    Text(
                        text = stringResource(R.string.reader_comparison_original_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .testTag("reader-comparison-inspect-original-unavailable"),
                    )
                }
            } else {
                Image(
                    painter = originalPainter,
                    contentDescription = stringResource(R.string.image_post_processing_original),
                    contentScale = ContentScale.Fit,
                    colorFilter = null,
                    modifier = transformModifier.testTag("reader-comparison-inspect-original"),
                )
                if (originalNativeOverlay != null && originalNativeOverlay.region == computedVisibleRegion) {
                    val r = originalNativeOverlay.region
                    Image(
                        bitmap = originalNativeOverlay.bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        filterQuality = overlayFilterQuality,
                        colorFilter = null,
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absoluteOffset { IntOffset(r.screenLeftPx.roundToInt(), r.screenTopPx.roundToInt()) }
                            .size(
                                width = with(density) { r.screenWidthPx.toDp() },
                                height = with(density) { r.screenHeightPx.toDp() },
                            ),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(left = splitX) {
                            this@drawWithContent.drawContent()
                        }
                    },
            ) {
                if (!scalingConfig.isDefault && processedBitmap != null && scaledCache != null) {
                    ScaledFitResultImage(
                        bitmap = processedBitmap,
                        colorFilter = composeColorFilter,
                        scalingConfig = scalingConfig,
                        scaledCache = scaledCache,
                        scaledCacheRevisionState = scaledCacheRevisionState,
                        isInteracting = isGestureActive,
                        canvasScale = zoomScale,
                        contentDescription = stringResource(R.string.image_post_processing_result),
                        modifier = transformModifier.testTag("reader-comparison-inspect-result"),
                    )
                } else {
                    Image(
                        painter = processedPainter,
                        contentDescription = stringResource(R.string.image_post_processing_result),
                        contentScale = ContentScale.Fit,
                        colorFilter = composeColorFilter,
                        modifier = transformModifier.testTag("reader-comparison-inspect-result"),
                    )
                }
                if (processedNativeOverlay != null && processedNativeOverlay.region == computedVisibleRegion) {
                    val r = processedNativeOverlay.region
                    val overlayModifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset { IntOffset(r.screenLeftPx.roundToInt(), r.screenTopPx.roundToInt()) }
                        .size(
                            width = with(density) { r.screenWidthPx.toDp() },
                            height = with(density) { r.screenHeightPx.toDp() },
                        )
                    if (!scalingConfig.isDefault && scaledCache != null) {
                        val drawingView = LocalView.current
                        Canvas(modifier = overlayModifier) {
                            scaledCache.beginDraw(drawingView.drawingTime)
                            @Suppress("UNUSED_EXPRESSION")
                            scaledCacheRevisionState?.value
                            val dstW = size.width.roundToInt().coerceAtLeast(1)
                            val dstH = size.height.roundToInt().coerceAtLeast(1)
                            drawScaledReaderImage(
                                image = processedNativeOverlay.bitmap,
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(dstW, dstH),
                                colorFilter = composeColorFilter,
                                scalingConfig = scalingConfig,
                                scaledCache = scaledCache,
                                isInteracting = isGestureActive,
                                canvasScale = 1f,
                                defaultFilterQuality = overlayFilterQuality,
                            )
                        }
                    } else {
                        Image(
                            bitmap = processedNativeOverlay.bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            filterQuality = overlayFilterQuality,
                            colorFilter = composeColorFilter,
                            modifier = overlayModifier,
                        )
                    }
                }
            }
        }

        // Dedicated vertical divider handle (physical X origin in both LTR & RTL).
        if (viewportSize.width > 0) {
            val hitWidthPx = with(density) { 48.dp.toPx() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset { IntOffset((splitX - hitWidthPx / 2f).roundToInt(), 0) }
                    .width(48.dp)
                    .fillMaxHeight()
                    .testTag("reader-comparison-inspect-divider-handle")
                    .semantics {
                        contentDescription = dividerDescription
                        stateDescription = "${(splitFraction * 100f).roundToInt()}%"
                        progressBarRangeInfo = ProgressBarRangeInfo(splitFraction, 0f..1f)
                        setProgress { target ->
                            splitFraction = target.coerceIn(0f, 1f)
                            true
                        }
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val step = when (event.key) {
                            Key.DirectionLeft -> -INSPECT_KEYBOARD_SPLIT_STEP
                            Key.DirectionRight -> INSPECT_KEYBOARD_SPLIT_STEP
                            else -> return@onPreviewKeyEvent false
                        }
                        splitFraction = (splitFraction + step).coerceIn(0f, 1f)
                        true
                    }
                    .focusable()
                    .pointerInput(viewportSize) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val dx = change.positionChange().x
                                if (dx != 0f && viewportSize.width > 0) {
                                    change.consume()
                                    splitFraction = (splitFraction + dx / viewportSize.width).coerceIn(0f, 1f)
                                }
                            }
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.92f)),
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "⇔",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
            }
        }

        // Top bar: Original / Result labels, Fit / 1:1 toggle, Close.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            ComparisonCornerBadge(
                text = stringResource(R.string.image_post_processing_original),
                active = splitFraction >= 0.99f,
                onClick = { splitFraction = 1f },
            )
            Spacer(Modifier.width(8.dp))
            ComparisonCornerBadge(
                text = stringResource(R.string.image_post_processing_result),
                active = splitFraction <= 0.01f,
                onClick = { splitFraction = 0f },
            )
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = {
                    zoomScale = resolveInspectToggleTargetScale(
                        zoomScale = zoomScale,
                        nativeScale = nativeScale ?: 2f,
                        minZoomScale = minZoomScale,
                        maxZoomScale = maxZoomScale,
                    )
                    panOffset = Offset.Zero
                },
                shape = Capsule(),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                modifier = Modifier.testTag("reader-comparison-inspect-zoom-toggle"),
            ) {
                Text(
                    text = if (isAtReachableTarget) {
                        stringResource(R.string.reader_comparison_inspect_fit)
                    } else {
                        stringResource(R.string.reader_comparison_inspect_actual)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Bottom readout: native pixel percentage (100% == 1:1 native) and wipe split %.
        Surface(
            shape = Capsule(),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .testTag("reader-comparison-inspect-readout"),
        ) {
            val pct = (splitFraction * 100f).roundToInt()
            val previewLabel = stringResource(R.string.reader_comparison_inspect_preview)
            val nativePct = if (sourceSize != Size.Unspecified && sourceSize.width > 0f) {
                computeInspectNativePercent(
                    fitWidthPx = fitRect.width,
                    zoomScale = zoomScale,
                    sourceWidthPx = sourceSize.width,
                )
            } else {
                null
            }
            val scaleText = when {
                isTrueNative && nativePct != null -> "1:1 ($nativePct%)"
                !isNativeResolutionLoaded && nativePct != null -> "$previewLabel · $nativePct%"
                nativePct != null -> "$nativePct%"
                !isNativeResolutionLoaded -> "$previewLabel · ${(zoomScale * 100f).roundToInt()}%"
                else -> "${(zoomScale * 100f).roundToInt()}%"
            }
            Text(
                text = "$scaleText · $pct%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
