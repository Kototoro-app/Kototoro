package org.skepsun.kototoro.reader.ui.compose

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntRect
import me.saket.telephoto.subsamplingimage.ImageBitmapOptions
import me.saket.telephoto.subsamplingimage.SubSamplingImage
import me.saket.telephoto.subsamplingimage.SubSamplingImageErrorReporter
import me.saket.telephoto.subsamplingimage.SubSamplingImageSource
import me.saket.telephoto.subsamplingimage.rememberSubSamplingImageState
import me.saket.telephoto.zoomable.EnabledZoomGestures
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import kotlinx.coroutines.flow.distinctUntilChanged
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

@Composable
internal fun ComposeWebtoonStaticSubsamplingImage(
    uri: Uri,
    isPageVisible: Boolean,
    pageKey: Long? = null,
    split: ReaderPageSplit,
    cropBounds: IntRect?,
    bitmapConfig: Bitmap.Config,
    colorFilter: ColorFilter?,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    onImageError: (Throwable) -> Unit,
    placeholder: @Composable () -> Unit,
    isEnhanced: Boolean = false,
    modifier: Modifier = Modifier,
) {
    ComposeTelephotoSubsamplingImage(
        uri = uri,
        pageKey = pageKey,
        split = split,
        cropBounds = cropBounds,
        bitmapConfig = bitmapConfig,
        colorFilter = colorFilter,
        contentScale = ContentScale.FillWidth,
        isPageVisible = isPageVisible,
        contentAlignment = Alignment.TopCenter,
        gestures = EnabledZoomGestures.None,
        onImageSizeResolved = onImageSizeResolved,
        onImageError = onImageError,
        placeholder = placeholder,
        isEnhanced = isEnhanced,
        modifier = modifier,
    )
}

@Composable
internal fun ComposePagedTelephotoImage(
    uri: Uri,
    isPageVisible: Boolean,
    pageKey: Long,
    split: ReaderPageSplit,
    cropBounds: IntRect?,
    bitmapConfig: Bitmap.Config,
    colorFilter: ColorFilter?,
    zoomMode: ZoomMode,
    zoomCommand: ComposeReaderZoomCommand?,
    isZoomEnabled: Boolean,
    isAnimationEnabled: Boolean,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    onImageError: (Throwable) -> Unit,
    onZoomedChanged: (Boolean) -> Unit = {},
    contentAlignmentOverride: Alignment? = null,
    placeholder: (@Composable () -> Unit)? = null,
    isEnhanced: Boolean = false,
    modifier: Modifier = Modifier,
) {
    ComposeTelephotoSubsamplingImage(
        uri = uri,
        pageKey = pageKey,
        split = split,
        cropBounds = cropBounds,
        bitmapConfig = bitmapConfig,
        colorFilter = colorFilter,
        contentScale = when (zoomMode) {
            ZoomMode.FIT_CENTER, ZoomMode.KEEP_START -> ContentScale.Fit
            ZoomMode.FIT_HEIGHT -> ContentScale.FillHeight
            ZoomMode.FIT_WIDTH -> ContentScale.FillWidth
        },
        contentAlignment = contentAlignmentOverride
            ?: if (zoomMode == ZoomMode.KEEP_START) Alignment.TopCenter else Alignment.Center,
        initialZoomMode = zoomMode,
        isPageVisible = isPageVisible,
        placeholder = placeholder,
        gestures = if (isZoomEnabled) EnabledZoomGestures.ZoomAndPan else EnabledZoomGestures.None,
        zoomCommand = zoomCommand,
        isAnimationEnabled = isAnimationEnabled,
        onImageSizeResolved = onImageSizeResolved,
        onImageError = onImageError,
        onZoomedChanged = onZoomedChanged,
        isEnhanced = isEnhanced,
        modifier = modifier,
    )
}

@Composable
private fun ComposeTelephotoSubsamplingImage(
    uri: Uri,
    isPageVisible: Boolean,
    pageKey: Long? = null,
    split: ReaderPageSplit = ReaderPageSplit.NONE,
    cropBounds: IntRect? = null,
    bitmapConfig: Bitmap.Config,
    colorFilter: ColorFilter?,
    contentScale: ContentScale,
    contentAlignment: Alignment,
    initialZoomMode: ZoomMode? = null,
    gestures: EnabledZoomGestures,
    zoomCommand: ComposeReaderZoomCommand? = null,
    isAnimationEnabled: Boolean = false,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    onImageError: (Throwable) -> Unit,
    onZoomedChanged: (Boolean) -> Unit = {},
    placeholder: (@Composable () -> Unit)? = null,
    isEnhanced: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val metricsStore = LocalReaderPageMetricsStore.current
    val externalScale = LocalReaderExternalScale.current
    val pageSlot = LocalReaderPageSlot.current
    val panTurnHost = LocalPagedPanTurnHost.current
    val panScope = rememberCoroutineScope()
    val currentOnImageSizeResolved by rememberUpdatedState(onImageSizeResolved)
    val currentOnImageError by rememberUpdatedState(onImageError)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)
    var uncroppedOriginalSize by remember(uri, pageKey) { mutableStateOf<IntSize?>(null) }
    val imageSource = remember(uri, split, cropBounds, context) {
        val source = if (uri.isMihonNativeImage() || uri.isContentZipUri()) {
            NativeSubSamplingImageSource(context, uri)
        } else if (uri.isZipUri()) {
            val entryName = uri.fragment
            if (entryName != null) {
                ZipSubSamplingImageSource(
                    zipFile = File(uri.schemeSpecificPart),
                    entryName = entryName,
                )
            } else {
                null
            }
        } else {
            SubSamplingImageSource.contentUriOrNull(uri)
        }
        source?.withRegion(
            cropBounds = cropBounds,
            split = split,
            onOriginalSizeResolved = { fullSize -> uncroppedOriginalSize = fullSize },
        )
    }
    if (imageSource == null) {
        LaunchedEffect(uri) {
            currentOnImageError(IOException("URI is not supported by Telephoto: $uri"))
        }
        return
    }
    val imageOptions = remember(bitmapConfig) {
        ImageBitmapOptions(config = bitmapConfig.toImageBitmapConfig())
    }
    val errorReporter = remember {
        object : SubSamplingImageErrorReporter {
            override fun onImageLoadingFailed(e: IOException, imageSource: SubSamplingImageSource) {
                currentOnImageError(e)
            }
        }
    }
    val zoomableState = key(uri, pageKey, split) {
        rememberZoomableState(zoomSpec = ReaderTelephotoZoomSpec)
    }
    var viewportSize by remember(uri, pageKey, split) { mutableStateOf(IntSize.Zero) }
    var initialZoomApplied by remember(uri, pageKey, split, initialZoomMode) { mutableStateOf(false) }
    SideEffect {
        zoomableState.contentScale = contentScale
        zoomableState.contentAlignment = contentAlignment
    }
    LaunchedEffect(uri, pageKey, split, zoomableState) {
        snapshotFlow { (zoomableState.zoomFraction ?: 0f) > ZOOMED_EPSILON }
            .distinctUntilChanged()
            .collect(currentOnZoomedChanged)
    }
    DisposableEffect(uri, pageKey, split) {
        onDispose { currentOnZoomedChanged(false) }
    }
    if (panTurnHost != null && isPageVisible && gestures != EnabledZoomGestures.None) {
        val currentIsAnimationEnabled = rememberUpdatedState(isAnimationEnabled)
        val telephotoPanState = remember(uri, pageKey, split, zoomableState) { TelephotoPanStepState() }
        DisposableEffect(panTurnHost, uri, pageKey, split, zoomableState, viewportSize) {
            val unregister = panTurnHost.register { delta ->
                tryPanTelephotoZoomable(
                    delta = delta,
                    readingDirection = panTurnHost.readingDirection,
                    zoomableState = zoomableState,
                    viewportWidth = viewportSize.width.toFloat(),
                    viewportHeight = viewportSize.height.toFloat(),
                    animate = currentIsAnimationEnabled.value,
                    scope = panScope,
                    panState = telephotoPanState,
                )
            }
            onDispose {
                telephotoPanState.cancel()
                unregister()
            }
        }
    }
    val imageState = rememberSubSamplingImageState(
        imageSource = imageSource,
        zoomableState = zoomableState,
        imageOptions = imageOptions,
        errorReporter = errorReporter,
    )
    val imageSize = imageState.imageSize
    LaunchedEffect(uri, pageKey, split, imageSize) {
        if (imageSize != null) {
            currentOnImageSizeResolved(imageSize.width, imageSize.height)
        }
    }
    val metricsObserved = metricsStore?.isObserved?.collectAsState()?.value == true
    if (metricsObserved && metricsStore != null && pageKey != null && imageSize != null) {
        LaunchedEffect(
            metricsStore,
            pageKey,
            uri,
            split,
            cropBounds,
            isEnhanced,
            imageSize,
            uncroppedOriginalSize,
            viewportSize,
            pageSlot,
            zoomableState,
        ) {
            val isRegionCropped = cropBounds != null
            val isRegionSplit = split != ReaderPageSplit.NONE
            val originalSize = when {
                isEnhanced -> null
                uncroppedOriginalSize != null -> uncroppedOriginalSize
                !isRegionCropped && !isRegionSplit -> imageSize
                else -> null
            }
            snapshotFlow {
                val scale = externalScale()
                val tx = zoomableState.contentTransformation
                val projected = if (tx.isSpecified && tx.contentSize.width > 0f && tx.contentSize.height > 0f) {
                    IntSize(
                        width = (tx.contentSize.width * tx.scale.scaleX * scale).roundToInt().coerceAtLeast(1),
                        height = (tx.contentSize.height * tx.scale.scaleY * scale).roundToInt().coerceAtLeast(1),
                    )
                } else if (viewportSize.width > 0 && viewportSize.height > 0) {
                    computeProjectedPageSizePx(
                        viewportWidth = viewportSize.width,
                        viewportHeight = viewportSize.height,
                        sourceWidth = imageSize.width,
                        sourceHeight = imageSize.height,
                        zoomMode = initialZoomMode ?: ZoomMode.FIT_WIDTH,
                        zoomScale = scale,
                    )
                } else {
                    null
                }
                projected
            }.distinctUntilChanged().collect { displayed ->
                if (displayed != null) {
                    metricsStore.report(
                        ReaderPageResolutionInfo(
                            pageKey = pageKey,
                            originalWidthPx = originalSize?.width,
                            originalHeightPx = originalSize?.height,
                            regionWidthPx = if (isRegionCropped || isRegionSplit) imageSize.width else null,
                            regionHeightPx = if (isRegionCropped || isRegionSplit) imageSize.height else null,
                            // The region is cut from the decoder's full image, which is the SR output when
                            // enhanced; the store rescales it into original space.
                            regionSourceWidthPx = uncroppedOriginalSize?.width,
                            regionSourceHeightPx = uncroppedOriginalSize?.height,
                            isEnhancedSource = isEnhanced,
                            displayedWidthPx = displayed.width,
                            displayedHeightPx = displayed.height,
                            isCropped = isRegionCropped,
                            isSplit = isRegionSplit,
                            pageSlot = pageSlot,
                            rendererName = "TelephotoSubsampling",
                        ),
                    )
                }
            }
        }
    }
    LaunchedEffect(uri, pageKey, split, initialZoomMode, imageSize, viewportSize) {
        if (!initialZoomApplied && imageSize != null && viewportSize.width > 0 && viewportSize.height > 0) {
            // The zoomable state survives a scale-mode recomposition. Reset it before applying
            // the new baseline, otherwise switching back to Keep at start compounds the scale.
            zoomableState.resetZoom(animationSpec = snap())
            if (initialZoomMode == ZoomMode.KEEP_START) {
                zoomableState.zoomBy(
                    zoomFactor = initialReaderScale(
                        mode = initialZoomMode,
                        viewportWidth = viewportSize.width,
                        viewportHeight = viewportSize.height,
                        imageWidth = imageSize.width,
                        imageHeight = imageSize.height,
                    ),
                    animationSpec = snap(),
                )
            }
            initialZoomApplied = true
        }
    }
    LaunchedEffect(uri, zoomCommand) {
        if (zoomCommand != null && zoomCommand.pageKey == pageKey) {
            zoomableState.zoomBy(
                zoomFactor = zoomCommand.factor,
                animationSpec = if (isAnimationEnabled) tween(220) else snap(),
            )
        }
    }
    val display = LocalReviewDisplay.current
    val fullSize = uncroppedOriginalSize
    val placement = if (display != null && pageKey != null && isPageVisible && !isEnhanced &&
        display.syncFocusedKey() == pageKey && fullSize != null && imageState.isImageDisplayedInFullQuality
    ) {
        reviewPlacement(display, pageKey, uri, fullSize, imageRegion(fullSize, cropBounds, split), zoomableState)
    } else Modifier
    val bubble = Modifier.bubbleLookupSurface { area ->
        val tx = zoomableState.contentTransformation
        if (isEnhanced || pageKey == null || fullSize == null || !isPageVisible ||
            !imageState.isImageDisplayedInFullQuality || !tx.isSpecified) return@bubbleLookupSurface null
        val bounds = Rect(
            tx.offset.x, tx.offset.y, tx.offset.x + tx.contentSize.width * tx.scale.scaleX,
            tx.offset.y + tx.contentSize.height * tx.scale.scaleY,
        )
        if (!bounds.contains(area.center)) return@bubbleLookupSurface null
        visiblePageFraction(area, bounds, imageRegion(fullSize, cropBounds, split), fullSize)
            ?.let { BubblePage(pageKey, uri, it) }
    }
    Box(modifier = modifier.onSizeChanged { viewportSize = it }.then(placement).then(bubble)) {
        if (!imageState.isImageDisplayedInFullQuality) {
            placeholder?.invoke()
        }
        SubSamplingImage(
            state = imageState,
            contentDescription = null,
            colorFilter = colorFilter,
            modifier = Modifier
                .fillMaxSize()
                .reverseTelephotoDoubleTapDrag(zoomableState, gestures != EnabledZoomGestures.None)
                .zoomable(
                    state = zoomableState,
                    gestures = gestures,
                    onDoubleClick = ReaderTelephotoDoubleClickListener,
                ),
        )
    }
}

private const val ZOOMED_EPSILON = 0.001f

internal fun Bitmap.Config.toImageBitmapConfig(): ImageBitmapConfig = when (this) {
    Bitmap.Config.RGB_565 -> ImageBitmapConfig.Rgb565
    else -> ImageBitmapConfig.Argb8888
}
