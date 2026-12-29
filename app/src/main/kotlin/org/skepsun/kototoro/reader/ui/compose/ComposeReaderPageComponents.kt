package org.skepsun.kototoro.reader.ui.compose

import android.graphics.Bitmap
import android.net.Uri
import android.graphics.drawable.Animatable
import android.view.ViewConfiguration
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.DrawableImage
import coil3.request.SuccessResult
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import me.saket.telephoto.zoomable.EnabledZoomGestures
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.PagedPanStepResolver
import org.skepsun.kototoro.reader.core.SceneReadingDirection
import org.skepsun.kototoro.reader.core.ZoomMode
import androidx.compose.runtime.staticCompositionLocalOf
import me.saket.telephoto.zoomable.ZoomableState
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.reader.image.ReaderImageLoadState
import org.skepsun.kototoro.reader.image.ReaderImagePipeline
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.reader.ui.pager.ReaderAutoBackground
import org.skepsun.kototoro.reader.ui.pager.ReaderPageSplit
import kotlin.math.roundToInt

@Composable
internal fun ComposeReaderPage(
    page: ReaderPage,
    imageLoader: ImageLoader,
    imagePipeline: ComposeReaderImagePipeline,
    aspectRatio: Float? = null,
    placeholderMinHeight: Dp? = null,
    onImageSizeResolved: (width: Int, height: Int) -> Unit = { _, _ -> },
    zoomCommand: ComposeReaderZoomCommand? = null,
    isZoomEnabled: Boolean = true,
    onShowErrorDetails: (Throwable, String?) -> Unit = { _, _ -> },
    onRetryError: (Throwable, retry: () -> Unit) -> Unit = { _, retry -> retry() },
    resolveErrorStringId: (Throwable) -> Int = { 0 },
    isAnimationEnabled: Boolean = true,
    readerBackground: ReaderBackground = ReaderBackground.BLACK,
    readerBackgroundColor: Int = android.graphics.Color.BLACK,
    bookBackgroundTint: Int? = null,
    imageColorFilter: ColorFilter? = null,
    bitmapConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    isCropEnabled: Boolean = false,
    zoomMode: ZoomMode = ZoomMode.FIT_CENTER,
    isPageVisible: Boolean = true,
    isReaderOptimizationEnabled: Boolean = false,
    applyPageBackground: Boolean = true,
    pageBackgroundColorOverride: Int? = null,
    onAutoBackgroundResolved: (Int) -> Unit = {},
    onZoomedChanged: (Boolean) -> Unit = {},
    pageAlignment: Alignment? = null,
    seekPreview: ImageBitmap? = null,
    modifier: Modifier = Modifier,
) {
    if (page.isChapterBreak) {
        // Opaque like an image page: the stacking animations (advanced, simulation) draw neighbouring pages
        // underneath, and a transparent break page would show them through.
        val breakBackground = if (applyPageBackground || pageBackgroundColorOverride != null) {
            Color(pageBackgroundColorOverride ?: readerBackgroundColor)
        } else {
            Color.Transparent
        }
        ReaderChapterBreakPage(page, modifier.background(breakBackground))
        return
    }
    var retryKey by remember(page.readerKey) { mutableIntStateOf(0) }
    var renderError by remember(page.readerKey) { mutableStateOf<Throwable?>(null) }
    var forceCoil by remember(page.readerKey) { mutableStateOf(false) }
    val state by produceState<ComposeReaderImageState>(
        initialValue = imagePipeline.cachedState(page.readerKey) ?: ComposeReaderImageState.LoadingOriginal,
        key1 = page.readerKey,
        key2 = retryKey,
    ) {
        imagePipeline.observe(page, force = retryKey > 0).collect { value = it }
    }
    val displayUri = when (val value = state) {
        is ComposeReaderImageState.OriginalReady -> value.original
        is ComposeReaderImageState.Enhancing -> value.original
        is ComposeReaderImageState.EnhancedReady -> value.enhanced
        else -> null
    }
    val cropBoundsState = rememberReaderCropBounds(displayUri, isCropEnabled, imagePipeline)
    val cropBounds = (cropBoundsState as? ReaderCropBoundsState.Ready)?.bounds
    LaunchedEffect(displayUri) {
        renderError = null
    }
    var autoBackgroundColor by remember(page.readerKey) { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    LaunchedEffect(page.readerKey, displayUri, readerBackground) {
        if (readerBackground != ReaderBackground.AUTO || displayUri == null) return@LaunchedEffect
        val result = imageLoader.execute(
            ImageRequest.Builder(context)
                .data(displayUri)
                .size(AUTO_BACKGROUND_SAMPLE_SIZE, AUTO_BACKGROUND_SAMPLE_SIZE)
                .allowHardware(false)
                .build(),
        ) as? SuccessResult ?: return@LaunchedEffect
        val resolved = withContext(Dispatchers.Default) {
            ReaderAutoBackground.resolve(result.image.toBitmap())
        }
        autoBackgroundColor = resolved
        onAutoBackgroundResolved(resolved)
    }
    val rawPageBackgroundColor = if (readerBackground == ReaderBackground.AUTO) {
        autoBackgroundColor ?: readerBackgroundColor
    } else {
        readerBackgroundColor
    }
    val pageBackgroundColor = if (readerBackground == ReaderBackground.AUTO) {
        applyAutomaticBookBackgroundTint(rawPageBackgroundColor, bookBackgroundTint)
    } else {
        rawPageBackgroundColor
    }
    val effectivePageBackgroundColor = pageBackgroundColorOverride ?: pageBackgroundColor

    Box(
        modifier = modifier
            .then(aspectRatio?.let { Modifier.aspectRatio(it) } ?: Modifier)
            .then(
                if (aspectRatio == null && placeholderMinHeight != null) {
                    Modifier.heightIn(min = placeholderMinHeight)
                } else {
                    Modifier
                },
            )
            .background(
                if (applyPageBackground || pageBackgroundColorOverride != null) {
                    Color(effectivePageBackgroundColor)
                } else {
                    Color.Transparent
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val placeholder: (@Composable () -> Unit)? = if (seekPreview != null && retryKey == 0) {
                {
                    Image(
                        bitmap = seekPreview,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        colorFilter = imageColorFilter,
                        alignment = if (zoomMode == ZoomMode.KEEP_START) Alignment.TopCenter else Alignment.Center,
                        contentScale = when (zoomMode) {
                            ZoomMode.FIT_WIDTH -> ContentScale.FillWidth
                            ZoomMode.FIT_HEIGHT -> ContentScale.FillHeight
                            else -> ContentScale.Fit
                        },
                    )
                }
            } else null
            if (placeholder != null && renderError == null && state !is ComposeReaderImageState.Failed &&
                (displayUri == null || cropBoundsState == ReaderCropBoundsState.Loading)
            ) {
                placeholder()
            } else if (cropBoundsState == ReaderCropBoundsState.Loading) {
                ReaderPageLoading(progress = null)
            } else if (renderError != null) {
            ReaderPageError(
                cause = renderError!!,
                onRetry = { onRetryError(renderError!!) { retryKey++ } },
                resolveStringId = resolveErrorStringId(renderError!!),
                onShowDetails = { onShowErrorDetails(renderError!!, page.url) },
            )
            } else when (val value = state) {
                ComposeReaderImageState.LoadingOriginal -> ReaderPageLoading(progress = null)
                is ComposeReaderImageState.Downloading -> ReaderPageLoading(progress = value.progress)
                is ComposeReaderImageState.PreviewReady -> ReaderPreviewImage(
                    page = page,
                    previewUrl = value.previewUrl,
                    imageLoader = imageLoader,
                    colorFilter = imageColorFilter,
                    isCropEnabled = isCropEnabled,
                    isReaderOptimizationEnabled = isReaderOptimizationEnabled,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            is ComposeReaderImageState.OriginalReady,
            is ComposeReaderImageState.Enhancing,
            is ComposeReaderImageState.EnhancedReady,
            -> {
                val binding = resolvePagedReadyRenderBinding(
                    state = value,
                    imagePipeline = imagePipeline,
                    page = page,
                    onImageSizeResolved = onImageSizeResolved,
                )
                if (binding != null) {
                    PagedReaderImage(
                        uri = binding.uri,
                        imageLoader = imageLoader,
                        onImageSizeResolved = binding.onImageSizeResolved,
                        pageKey = page.readerKey,
                        split = page.split,
                        zoomCommand = zoomCommand,
                        isZoomEnabled = isZoomEnabled,
                        isAnimationEnabled = isAnimationEnabled,
                        colorFilter = imageColorFilter,
                        bitmapConfig = bitmapConfig,
                        cropBounds = cropBounds,
                        isCropEnabled = isCropEnabled,
                        zoomMode = zoomMode,
                        isAnimated = binding.isAnimated,
                        isPageVisible = isPageVisible,
                        isReaderOptimizationEnabled = isReaderOptimizationEnabled,
                        forceCoil = forceCoil,
                        placeholder = placeholder,
                        onZoomedChanged = onZoomedChanged,
                        onSubsamplingError = { forceCoil = true },
                        onImageError = { renderError = it },
                        pageAlignment = pageAlignment,
                        isEnhanced = binding.isEnhanced,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            is ComposeReaderImageState.Failed -> ReaderPageError(
                cause = value.cause,
                onRetry = { onRetryError(value.cause) { retryKey++ } },
                resolveStringId = resolveErrorStringId(value.cause),
                onShowDetails = { onShowErrorDetails(value.cause, page.url) },
            )
        }
        }
    }
}
internal data class PagedReadyRenderBinding(
    val uri: Uri,
    val isAnimated: Boolean,
    val isEnhanced: Boolean,
    val onImageSizeResolved: (Int, Int) -> Unit,
)

internal fun resolvePagedReadyRenderBinding(
    state: ComposeReaderImageState,
    imagePipeline: ComposeReaderImagePipeline,
    page: ReaderPage,
    onImageSizeResolved: (Int, Int) -> Unit,
): PagedReadyRenderBinding? = when (state) {
    is ComposeReaderImageState.OriginalReady -> PagedReadyRenderBinding(
        uri = state.original,
        isAnimated = state.isAnimated,
        isEnhanced = false,
        onImageSizeResolved = { width, height ->
            dispatchResolvedPageImageSize(imagePipeline, page, width, height, onImageSizeResolved)
        },
    )
    is ComposeReaderImageState.Enhancing -> PagedReadyRenderBinding(
        uri = state.original,
        isAnimated = false,
        isEnhanced = false,
        onImageSizeResolved = { width, height ->
            dispatchResolvedPageImageSize(imagePipeline, page, width, height, onImageSizeResolved)
        },
    )
    is ComposeReaderImageState.EnhancedReady -> PagedReadyRenderBinding(
        uri = state.enhanced,
        isAnimated = state.isAnimated,
        isEnhanced = true,
        onImageSizeResolved = { width, height ->
            dispatchResolvedPageImageSize(imagePipeline, page, width, height, onImageSizeResolved)
        },
    )
    else -> null
}

@Composable
internal fun ReaderPageError(
    cause: Throwable,
    onRetry: () -> Unit,
    onShowDetails: () -> Unit,
    resolveStringId: Int,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(16.dp),
    ) {
        Text(
            text = cause.localizedMessage.orEmpty(),
            color = MaterialTheme.colorScheme.error,
        )
        TvTextButton(onClick = onRetry) {
            Text(stringResource(resolveReaderErrorActionStringId(resolveStringId)))
        }
        TvTextButton(onClick = onShowDetails) {
            Text(stringResource(R.string.error_details))
        }
    }
}

/**
 * What a scene host draws over one page while the image pipeline has nothing to show for it.
 */
internal enum class SceneReaderPageOverlay {
    NONE,
    LOADING,
    ERROR,
}

/**
 * The overlay decision for one page of a scene host.
 *
 * Only an explicit [ReaderImageLoadState.Loading] asks for a spinner, and never while an asset is
 * already in hand. A state that is *unknown* must not be treated as loading either: the pipeline
 * drops the load state of pages that leave its resource window, and the scene hosts compose this
 * overlay for every visible page that has no asset yet - so "unknown" is the normal transient state
 * of a page that is about to be drawn. Reading it as loading made every page turn flash "加载中…"
 * at the start of the turn, even for pages whose bitmap was already decoded in the memory cache.
 *
 * [unresolvedIsLoading] is for the continuous hosts, which match the legacy webtoon reader: a page
 * scrolled into view with nothing to draw shows the spinner whatever the pipeline recorded, since
 * a blank placeholder gives no sign that anything is happening.
 */
internal fun resolveSceneReaderPageOverlay(
    state: ReaderImageLoadState?,
    hasRenderableAsset: Boolean,
    unresolvedIsLoading: Boolean = false,
): SceneReaderPageOverlay = when {
    state is ReaderImageLoadState.Failed -> SceneReaderPageOverlay.ERROR
    hasRenderableAsset -> SceneReaderPageOverlay.NONE
    state is ReaderImageLoadState.Loading -> SceneReaderPageOverlay.LOADING
    state == null && unresolvedIsLoading -> SceneReaderPageOverlay.LOADING
    else -> SceneReaderPageOverlay.NONE
}

/**
 * Per-page loading and error overlay shared by the scene hosts (paged, webtoon, horizontal).
 *
 * The asset check is what keeps a warm page turn free of a spinner: the pipeline keeps a page's
 * presentation asset while it is in the window, and a page that can already be drawn must not be
 * covered by a loading indicator.
 */
@Composable
internal fun SceneReaderPageLoadOverlay(
    pipeline: ReaderImagePipeline,
    pageId: PageId,
    page: ReaderPage?,
    onRetryError: (Throwable, retry: () -> Unit) -> Unit,
    onShowErrorDetails: (Throwable, String?) -> Unit,
    resolveErrorStringId: (Throwable) -> Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    unresolvedIsLoading: Boolean = false,
) {
    val states by pipeline.loadStates.collectAsStateWithLifecycle()
    val assets by pipeline.assets.collectAsStateWithLifecycle()
    val state = states[pageId]
    when (resolveSceneReaderPageOverlay(state, assets.containsKey(pageId), unresolvedIsLoading)) {
        SceneReaderPageOverlay.NONE -> Unit
        // The same indicator as the legacy readers draw on a loading page.
        SceneReaderPageOverlay.LOADING -> Box(modifier) {
            ReaderPageLoading((state as? ReaderImageLoadState.Loading)?.progress)
        }
        SceneReaderPageOverlay.ERROR -> {
            // Guarded by resolveSceneReaderPageOverlay above.
            val failure = state as ReaderImageLoadState.Failed
            Surface(
                modifier = modifier.padding(24.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                ReaderPageError(
                    cause = failure.cause,
                    onRetry = { onRetryError(failure.cause, onRetry) },
                    onShowDetails = { onShowErrorDetails(failure.cause, page?.url) },
                    resolveStringId = resolveErrorStringId(failure.cause),
                )
            }
        }
    }
}

@Composable
internal fun ReaderPageLoading(progress: Float?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (progress == null) {
            KototoroLoadingIndicator()
            Text(
                text = stringResource(R.string.loading_),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else {
            KototoroLoadingIndicator(progress = { progress })
            Text(
                text = "${(progress * 100).toInt()}%",
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

internal fun resolveReaderErrorActionStringId(resolveStringId: Int): Int =
    resolveStringId.takeIf { it != 0 } ?: R.string.try_again

@Composable
internal fun ReaderPreviewImage(
    page: ReaderPage,
    previewUrl: String,
    imageLoader: ImageLoader,
    contentScale: ContentScale,
    colorFilter: ColorFilter?,
    isCropEnabled: Boolean,
    isReaderOptimizationEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val request = remember(page.readerKey, previewUrl, isCropEnabled, isReaderOptimizationEnabled) {
        ImageRequest.Builder(context)
            .data(previewUrl)
            .mangaSourceExtra(page.source)
            .transformations(ComposeReaderPageTransformation(isCropEnabled, page.split))
            .apply {
                if (isReaderOptimizationEnabled) memoryCachePolicy(CachePolicy.READ_ONLY)
            }
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = imageLoader,
        contentDescription = null,
        contentScale = contentScale,
        colorFilter = colorFilter,
        modifier = modifier,
    )
}

@Composable
private fun PagedReaderImage(
    uri: Uri,
    imageLoader: ImageLoader,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    pageKey: Long,
    split: ReaderPageSplit,
    zoomCommand: ComposeReaderZoomCommand?,
    isZoomEnabled: Boolean,
    isAnimationEnabled: Boolean,
    colorFilter: ColorFilter?,
    bitmapConfig: Bitmap.Config,
    cropBounds: IntRect?,
    isCropEnabled: Boolean,
    isAnimated: Boolean,
    isPageVisible: Boolean,
    isReaderOptimizationEnabled: Boolean,
    zoomMode: ZoomMode,
    forceCoil: Boolean,
    placeholder: (@Composable () -> Unit)?,
    onZoomedChanged: (Boolean) -> Unit,
    onSubsamplingError: () -> Unit,
    onImageError: (Throwable) -> Unit,
    pageAlignment: Alignment? = null,
    isEnhanced: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (isAnimated) {
        TelephotoCoilReaderImage(
            uri = uri,
            imageLoader = imageLoader,
            pageKey = pageKey,
            zoomMode = zoomMode,
            zoomCommand = zoomCommand,
            isZoomEnabled = isZoomEnabled,
            isAnimationEnabled = isAnimationEnabled,
            colorFilter = colorFilter,
            isPageVisible = isPageVisible,
            isReaderOptimizationEnabled = isReaderOptimizationEnabled,
            onImageSizeResolved = onImageSizeResolved,
            onImageError = onImageError,
            onZoomedChanged = onZoomedChanged,
            contentAlignmentOverride = pageAlignment,
            modifier = modifier,
        )
    } else if (!forceCoil) {
        ComposePagedTelephotoImage(
            uri = uri,
            isPageVisible = isPageVisible,
            placeholder = placeholder,
            pageKey = pageKey,
            split = split,
            cropBounds = cropBounds,
            bitmapConfig = bitmapConfig,
            colorFilter = colorFilter,
            zoomMode = zoomMode,
            zoomCommand = zoomCommand,
            isZoomEnabled = isZoomEnabled,
            isAnimationEnabled = isAnimationEnabled,
            onImageSizeResolved = onImageSizeResolved,
            onImageError = { onSubsamplingError() },
            onZoomedChanged = onZoomedChanged,
            contentAlignmentOverride = pageAlignment,
            isEnhanced = isEnhanced,
            modifier = modifier,
        )
    } else {
        ZoomableReaderImage(
            uri = uri,
            imageLoader = imageLoader,
            onImageSizeResolved = onImageSizeResolved,
            pageKey = pageKey,
            split = split,
            zoomCommand = zoomCommand,
            isZoomEnabled = isZoomEnabled,
            isAnimationEnabled = isAnimationEnabled,
            colorFilter = colorFilter,
            isCropEnabled = isCropEnabled,
            isAnimated = isAnimated,
            isPageVisible = isPageVisible,
            isReaderOptimizationEnabled = isReaderOptimizationEnabled,
            zoomMode = zoomMode,
            onImageError = onImageError,
            onZoomedChanged = onZoomedChanged,
            contentAlignmentOverride = pageAlignment,
            isEnhanced = isEnhanced,
            modifier = modifier,
        )
    }
}

@Composable
internal fun TelephotoCoilReaderImage(
    uri: Uri,
    imageLoader: ImageLoader,
    pageKey: Long,
    zoomMode: ZoomMode?,
    zoomCommand: ComposeReaderZoomCommand?,
    isZoomEnabled: Boolean,
    isAnimationEnabled: Boolean,
    colorFilter: ColorFilter?,
    isPageVisible: Boolean,
    isReaderOptimizationEnabled: Boolean,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    onImageError: (Throwable) -> Unit,
    onZoomedChanged: (Boolean) -> Unit = {},
    contentAlignmentOverride: Alignment? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val metricsStore = LocalReaderPageMetricsStore.current
    val externalScale = LocalReaderExternalScale.current
    val pageSlot = LocalReaderPageSlot.current
    val panTurnHost = LocalPagedPanTurnHost.current
    val panScope = rememberCoroutineScope()
    val currentOnImageSizeResolved by rememberUpdatedState(onImageSizeResolved)
    val currentOnImageError by rememberUpdatedState(onImageError)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)
    var animatable by remember(uri) { mutableStateOf<Animatable?>(null) }
    var imageSize by remember(uri, pageKey) { mutableStateOf(IntSize.Zero) }
    var viewportSize by remember(uri, pageKey) { mutableStateOf(IntSize.Zero) }
    var initialZoomApplied by remember(uri, pageKey, zoomMode) { mutableStateOf(false) }
    AnimatedDrawableLifecycle(animatable, isPageVisible)
    val zoomableState = key(uri, pageKey) {
        rememberZoomableState(zoomSpec = ReaderTelephotoZoomSpec)
    }
    val imageState = key(uri, pageKey) { rememberZoomableImageState(zoomableState) }
    val contentScale = when (zoomMode) {
        ZoomMode.FIT_HEIGHT -> ContentScale.FillHeight
        ZoomMode.FIT_WIDTH -> ContentScale.FillWidth
        ZoomMode.FIT_CENTER, ZoomMode.KEEP_START -> ContentScale.Fit
        null -> ContentScale.FillWidth
    }
    val alignment = contentAlignmentOverride
        ?: if (zoomMode == null || zoomMode == ZoomMode.KEEP_START) Alignment.TopCenter else Alignment.Center
    SideEffect {
        zoomableState.contentScale = contentScale
        zoomableState.contentAlignment = alignment
    }
    LaunchedEffect(uri, pageKey, zoomableState) {
        snapshotFlow { (zoomableState.zoomFraction ?: 0f) > PAGED_ZOOM_EPSILON }
            .distinctUntilChanged()
            .collect(currentOnZoomedChanged)
    }
    val metricsObserved = metricsStore?.isObserved?.collectAsState()?.value == true
    if (metricsObserved && metricsStore != null && imageSize != IntSize.Zero) {
        LaunchedEffect(metricsStore, pageKey, uri, imageSize, viewportSize, pageSlot, zoomableState) {
            snapshotFlow {
                val scale = externalScale()
                val tx = zoomableState.contentTransformation
                if (tx.isSpecified && tx.contentSize.width > 0f && tx.contentSize.height > 0f) {
                    IntSize(
                        width = (tx.contentSize.width * tx.scale.scaleX * scale).roundToInt().coerceAtLeast(1),
                        height = (tx.contentSize.height * tx.scale.scaleY * scale).roundToInt().coerceAtLeast(1),
                    )
                } else {
                    computeProjectedPageSizePx(
                        viewportWidth = viewportSize.width,
                        viewportHeight = viewportSize.height,
                        sourceWidth = imageSize.width,
                        sourceHeight = imageSize.height,
                        zoomMode = zoomMode ?: ZoomMode.FIT_WIDTH,
                        zoomScale = scale,
                    )
                }
            }.distinctUntilChanged().collect { displayed ->
                if (displayed != null) {
                    metricsStore.report(
                        ReaderPageResolutionInfo(
                            pageKey = pageKey,
                            // Coil's decoded drawable may be downsampled or enhanced; never treat it as
                            // authoritative Original dimensions.
                            originalWidthPx = null,
                            originalHeightPx = null,
                            displayedWidthPx = displayed.width,
                            displayedHeightPx = displayed.height,
                            pageSlot = pageSlot,
                            decodedWidthPx = imageSize.width,
                            decodedHeightPx = imageSize.height,
                            rendererName = "TelephotoCoil",
                        ),
                    )
                }
            }
        }
    }
    DisposableEffect(uri, pageKey) {
        onDispose { currentOnZoomedChanged(false) }
    }
    if (panTurnHost != null && isPageVisible && isZoomEnabled) {
        val currentIsAnimationEnabled = rememberUpdatedState(isAnimationEnabled)
        val telephotoPanState = remember(uri, pageKey, zoomableState) { TelephotoPanStepState() }
        DisposableEffect(panTurnHost, uri, pageKey, zoomableState, viewportSize) {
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
    val request = remember(
        uri,
        pageKey,
        isReaderOptimizationEnabled,
    ) {
        ImageRequest.Builder(context)
            .data(uri)
            .allowHardware(false)
            .apply {
                if (isReaderOptimizationEnabled) memoryCachePolicy(CachePolicy.DISABLED)
            }
            .listener(
                onSuccess = { _, result ->
                    animatable = (result.image as? DrawableImage)?.drawable as? Animatable
                    imageSize = IntSize(result.image.width, result.image.height)
                    currentOnImageSizeResolved(result.image.width, result.image.height)
                },
                onError = { _, result -> currentOnImageError(result.throwable) },
            )
            .build()
    }
    LaunchedEffect(uri, pageKey, zoomMode, imageSize, viewportSize) {
        if (!initialZoomApplied && imageSize != IntSize.Zero && viewportSize != IntSize.Zero) {
            // A scale mode changes the fitted content bounds while the Telephoto state is
            // intentionally retained for smooth recomposition. Reset the old transform first;
            // otherwise returning to Keep at start multiplies the previous zoom again.
            zoomableState.resetZoom(animationSpec = snap())
            if (zoomMode == ZoomMode.KEEP_START) {
                zoomableState.zoomBy(
                    zoomFactor = initialReaderScale(
                        zoomMode,
                        viewportSize.width,
                        viewportSize.height,
                        imageSize.width,
                        imageSize.height,
                    ),
                    animationSpec = snap(),
                )
            }
            initialZoomApplied = true
        }
    }
    LaunchedEffect(uri, pageKey, zoomCommand, isAnimationEnabled) {
        if (zoomCommand?.pageKey == pageKey) {
            zoomableState.zoomBy(
                zoomFactor = zoomCommand.factor,
                animationSpec = if (isAnimationEnabled) tween(220) else snap(),
            )
        }
    }
    ZoomableAsyncImage(
        model = request,
        imageLoader = imageLoader,
        state = imageState,
        contentDescription = null,
        gestures = if (isZoomEnabled) EnabledZoomGestures.ZoomAndPan else EnabledZoomGestures.None,
        contentScale = contentScale,
        alignment = alignment,
        colorFilter = colorFilter,
        onDoubleClick = ReaderTelephotoDoubleClickListener,
        modifier = modifier
            .onSizeChanged { viewportSize = it }
            .reverseTelephotoDoubleTapDrag(zoomableState, isZoomEnabled),
    )
}

@Composable
private fun ZoomableReaderImage(
    uri: Uri,
    imageLoader: ImageLoader,
    onImageSizeResolved: (width: Int, height: Int) -> Unit,
    pageKey: Long,
    split: ReaderPageSplit,
    zoomCommand: ComposeReaderZoomCommand?,
    isZoomEnabled: Boolean,
    isAnimationEnabled: Boolean,
    colorFilter: ColorFilter?,
    isCropEnabled: Boolean,
    isAnimated: Boolean,
    isPageVisible: Boolean,
    isReaderOptimizationEnabled: Boolean,
    zoomMode: ZoomMode,
    onImageError: (Throwable) -> Unit,
    onZoomedChanged: (Boolean) -> Unit,
    contentAlignmentOverride: Alignment? = null,
    isEnhanced: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reverseDoubleTapDrag = LocalReverseReaderDoubleTapDrag.current
    val doubleTapSlop = remember(context) {
        ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
    }
    val metricsStore = LocalReaderPageMetricsStore.current
    val externalScale = LocalReaderExternalScale.current
    val pageSlot = LocalReaderPageSlot.current
    val panTurnHost = LocalPagedPanTurnHost.current
    val zoomState = rememberSaveable(pageKey, zoomMode, saver = ReaderZoomState.Saver) { ReaderZoomState() }
    var viewportWidth by remember(pageKey) { mutableIntStateOf(0) }
    var viewportHeight by remember(pageKey) { mutableIntStateOf(0) }
    var imageWidth by remember(pageKey) { mutableIntStateOf(0) }
    var imageHeight by remember(pageKey) { mutableIntStateOf(0) }
    var initialScaleApplied by remember(pageKey, zoomMode) { mutableStateOf(false) }
    var transformVersion by remember(pageKey) { mutableIntStateOf(0) }
    val zoomAnimationScope = rememberCoroutineScope()
    var zoomAnimationJob by remember(pageKey) { mutableStateOf<Job?>(null) }
    var animatable by remember(uri) { mutableStateOf<Animatable?>(null) }
    AnimatedDrawableLifecycle(animatable, isPageVisible)
    val currentOnZoomedChanged by rememberUpdatedState(onZoomedChanged)
    LaunchedEffect(uri, pageKey, transformVersion) {
        currentOnZoomedChanged(zoomState.scale > PAGED_ZOOM_EPSILON + 1f)
    }
    val metricsObserved = metricsStore?.isObserved?.collectAsState()?.value == true
    if (metricsObserved && metricsStore != null && imageWidth > 0 && imageHeight > 0) {
        LaunchedEffect(
            metricsStore,
            pageKey,
            viewportWidth,
            viewportHeight,
            imageWidth,
            imageHeight,
            zoomMode,
            isCropEnabled,
            isEnhanced,
            split,
            pageSlot,
            transformVersion,
        ) {
            val isSplit = split != ReaderPageSplit.NONE
            snapshotFlow {
                computeProjectedPageSizePx(
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    sourceWidth = imageWidth,
                    sourceHeight = imageHeight,
                    zoomMode = zoomMode,
                    zoomScale = zoomState.scale * externalScale(),
                )
            }.distinctUntilChanged().collect { displayed ->
                if (displayed == null) return@collect
                metricsStore.report(
                    ReaderPageResolutionInfo(
                        pageKey = pageKey,
                        // Coil's decoded drawable may be downsampled or enhanced; never treat it as
                        // authoritative Original dimensions.
                        originalWidthPx = null,
                        originalHeightPx = null,
                        regionWidthPx = if (isCropEnabled || isSplit) imageWidth else null,
                        regionHeightPx = if (isCropEnabled || isSplit) imageHeight else null,
                        displayedWidthPx = displayed.width,
                        displayedHeightPx = displayed.height,
                        isCropped = isCropEnabled,
                        isSplit = isSplit,
                        isEnhancedSource = isEnhanced,
                        pageSlot = pageSlot,
                        decodedWidthPx = imageWidth,
                        decodedHeightPx = imageHeight,
                        rendererName = "CoilZoomable",
                    ),
                )
            }
        }
    }
    DisposableEffect(uri, pageKey) {
        onDispose { currentOnZoomedChanged(false) }
    }
    if (panTurnHost != null && isPageVisible && isZoomEnabled) {
        val currentIsAnimationEnabled = rememberUpdatedState(isAnimationEnabled)
        var pendingPanTarget by remember(uri, pageKey, zoomState) { mutableStateOf<Offset?>(null) }
        DisposableEffect(panTurnHost, uri, pageKey, zoomState, viewportWidth, viewportHeight) {
            val unregister = panTurnHost.register { delta ->
                val baseX = pendingPanTarget?.x ?: zoomState.offsetX
                val baseY = pendingPanTarget?.y ?: zoomState.offsetY
                val step = PagedPanStepResolver.resolveNextPanStep(
                    delta = delta,
                    readingDirection = panTurnHost.readingDirection,
                    currentOffsetX = baseX,
                    currentOffsetY = baseY,
                    panRangeX = zoomState.panRangeX(),
                    panRangeY = zoomState.panRangeY(),
                    viewportWidth = viewportWidth.toFloat(),
                    viewportHeight = viewportHeight.toFloat(),
                ) ?: return@register false
                zoomAnimationJob?.cancel()
                val target = Offset(step.offsetX, step.offsetY)
                val startX = zoomState.offsetX
                val startY = zoomState.offsetY
                val dx = target.x - startX
                val dy = target.y - startY
                if (currentIsAnimationEnabled.value) {
                    pendingPanTarget = target
                    var appliedX = 0f
                    var appliedY = 0f
                    zoomAnimationJob = zoomAnimationScope.launch {
                        val job = currentCoroutineContext().job
                        try {
                            animate(0f, 1f, animationSpec = tween(200)) { fraction, _ ->
                                val targetAppliedX = dx * fraction
                                val targetAppliedY = dy * fraction
                                zoomState.transform(targetAppliedX - appliedX, targetAppliedY - appliedY, 1f)
                                appliedX = targetAppliedX
                                appliedY = targetAppliedY
                                transformVersion++
                            }
                        } finally {
                            if (pendingPanTarget == target) pendingPanTarget = null
                            if (zoomAnimationJob === job) zoomAnimationJob = null
                        }
                    }
                } else {
                    pendingPanTarget = null
                    zoomState.transform(dx, dy, 1f)
                    transformVersion++
                }
                true
            }
            onDispose {
                pendingPanTarget = null
                unregister()
            }
        }
    }

    fun updateGeometry() {
        zoomState.updateGeometry(viewportWidth, viewportHeight, imageWidth, imageHeight, zoomMode)
        if (!initialScaleApplied && imageWidth > 0 && imageHeight > 0) {
            zoomState.zoomTo(initialReaderScale(zoomMode, viewportWidth, viewportHeight, imageWidth, imageHeight))
            initialScaleApplied = true
            transformVersion++
        }
    }

    suspend fun animateZoomTo(targetScale: Float) {
        if (!isAnimationEnabled) {
            zoomState.zoomTo(targetScale)
            transformVersion++
            return
        }
        animate(
            initialValue = zoomState.scale,
            targetValue = targetScale,
            animationSpec = tween(ZOOM_ANIMATION_DURATION_MS),
        ) { value, _ ->
            zoomState.zoomTo(value)
            transformVersion++
        }
    }

    LaunchedEffect(zoomCommand, isAnimationEnabled) {
        if (zoomCommand?.pageKey == pageKey) {
            val animationJob = currentCoroutineContext().job
            zoomAnimationJob = animationJob
            try {
                animateZoomTo(zoomState.targetScaleForFactor(zoomCommand.factor))
            } finally {
                if (zoomAnimationJob === animationJob) zoomAnimationJob = null
            }
        }
    }

    AsyncImage(
        model = remember(uri, pageKey, split, isCropEnabled, isAnimated, isReaderOptimizationEnabled) {
            ImageRequest.Builder(context)
                .data(uri)
                .allowHardware(!isAnimated)
                .apply {
                    if (!isAnimated) transformations(ComposeReaderPageTransformation(isCropEnabled, split))
                    if (isReaderOptimizationEnabled) memoryCachePolicy(CachePolicy.DISABLED)
                }
                .build()
        },
        imageLoader = imageLoader,
        contentDescription = null,
        alignment = contentAlignmentOverride ?: Alignment.Center,
        contentScale = when (zoomMode) {
            ZoomMode.FIT_CENTER,
            ZoomMode.KEEP_START -> ContentScale.Fit
            ZoomMode.FIT_HEIGHT -> ContentScale.FillHeight
            ZoomMode.FIT_WIDTH -> ContentScale.FillWidth
        },
        colorFilter = colorFilter,
        onSuccess = { result ->
            animatable = (result.result.image as? DrawableImage)?.drawable as? Animatable
            imageWidth = result.result.image.width
            imageHeight = result.result.image.height
            updateGeometry()
            onImageSizeResolved(imageWidth, imageHeight)
        },
        onError = { result -> onImageError(result.result.throwable) },
        modifier = modifier
            .onSizeChanged { size ->
                viewportWidth = size.width
                viewportHeight = size.height
                updateGeometry()
            }
            .then(
                if (isZoomEnabled) {
                    Modifier.pointerInput(uri, zoomMode, doubleTapSlop, reverseDoubleTapDrag) {
                        var lastTapPosition: Offset? = null
                        var lastTapUpAt = 0L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val isDoubleTap = isTapGridDoubleTapCandidate(
                                previousPosition = lastTapPosition,
                                previousTapAt = lastTapUpAt,
                                position = down.position,
                                now = down.uptimeMillis,
                                minTimeMillis = viewConfiguration.doubleTapMinTimeMillis,
                                timeoutMillis = viewConfiguration.doubleTapTimeoutMillis,
                                doubleTapSlop = doubleTapSlop,
                            )
                            lastTapPosition = null
                            if (isDoubleTap) {
                                zoomAnimationJob?.cancel()
                                val tapped = awaitReaderDoubleTapDrag(
                                    down = down,
                                    viewportHeight = size.height.toFloat(),
                                    startingScale = zoomState.scale,
                                    scaleRange = 1f..READER_MAX_ZOOM_SCALE,
                                    reverseDirection = reverseDoubleTapDrag,
                                    onScale = { scale ->
                                        zoomState.zoomTo(scale, focus = down.position)
                                        transformVersion++
                                    },
                                )
                                if (tapped) {
                                    zoomAnimationJob = zoomAnimationScope.launch {
                                        animateZoomTo(zoomState.doubleTapTargetScale())
                                    }
                                }
                                return@awaitEachGesture
                            }
                            awaitReaderTapRelease(down)?.let { tapUpAt ->
                                lastTapPosition = down.position
                                lastTapUpAt = tapUpAt
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                transformVersion
                scaleX = zoomState.scale
                scaleY = zoomState.scale
                translationX = zoomState.offsetX
                translationY = zoomState.offsetY
            }
            .then(
                if (isZoomEnabled) {
                    Modifier
                        .pointerInput(uri, zoomMode) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                zoomAnimationJob?.cancel()
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.any { it.isConsumed }) continue
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2 || zoomState.scale > 1f) {
                                        val pan = event.calculatePan()
                                        val consumption = zoomState.transform(pan.x, pan.y, event.calculateZoom())
                                        if (consumption.consumed) {
                                            event.changes.forEach { it.consume() }
                                            transformVersion++
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                } else {
                    Modifier
                },
            ),
    )
}

internal class PagedPanTurnHost(
    val readingDirection: SceneReadingDirection,
    val register: ((Int) -> Boolean) -> (() -> Unit),
)

internal val LocalPagedPanTurnHost = staticCompositionLocalOf<PagedPanTurnHost?> { null }

internal class TelephotoPanStepState {
    var job: Job? = null
    var targetOffset: Offset? = null

    fun cancel() {
        job?.cancel()
        job = null
        targetOffset = null
    }
}

/**
 * Resolves valid Telephoto `contentTransformation.offset` pan ranges in viewport coordinates.
 * Telephoto anchors `tx.offset` at `TransformOrigin(0f, 0f)` (top-left of scaled content in
 * viewport space), so overflowing axes always span `-(scaled - viewport)..0f` regardless of
 * `ContentScale` or `Alignment`.
 */
internal fun resolveTelephotoPanRanges(
    scaledWidth: Float,
    scaledHeight: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>> {
    val panRangeX = if (scaledWidth > viewportWidth) {
        -(scaledWidth - viewportWidth)..0f
    } else {
        currentOffsetX..currentOffsetX
    }
    val panRangeY = if (scaledHeight > viewportHeight) {
        -(scaledHeight - viewportHeight)..0f
    } else {
        currentOffsetY..currentOffsetY
    }
    return panRangeX to panRangeY
}

internal fun tryPanTelephotoZoomable(
    delta: Int,
    readingDirection: SceneReadingDirection,
    zoomableState: ZoomableState,
    viewportWidth: Float,
    viewportHeight: Float,
    animate: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
    panState: TelephotoPanStepState = TelephotoPanStepState(),
): Boolean {
    if (delta == 0 || viewportWidth <= 0f || viewportHeight <= 0f) return false
    val tx = zoomableState.contentTransformation
    if (!tx.isSpecified || tx.contentSize.width <= 0f || tx.contentSize.height <= 0f) return false
    val scaledW = tx.contentSize.width * tx.scale.scaleX
    val scaledH = tx.contentSize.height * tx.scale.scaleY
    val base = panState.targetOffset ?: tx.offset
    val (panRangeX, panRangeY) = resolveTelephotoPanRanges(
        scaledWidth = scaledW,
        scaledHeight = scaledH,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        currentOffsetX = base.x,
        currentOffsetY = base.y,
    )
    val step = PagedPanStepResolver.resolveNextPanStep(
        delta = delta,
        readingDirection = readingDirection,
        currentOffsetX = base.x,
        currentOffsetY = base.y,
        panRangeX = panRangeX,
        panRangeY = panRangeY,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
    ) ?: return false
    val target = Offset(step.offsetX, step.offsetY)
    val panDelta = Offset(target.x - tx.offset.x, target.y - tx.offset.y)
    panState.job?.cancel()
    panState.targetOffset = target
    panState.job = scope.launch {
        val job = currentCoroutineContext().job
        try {
            zoomableState.panBy(
                offset = panDelta,
                animationSpec = if (animate) tween(200) else snap(),
            )
        } finally {
            if (panState.targetOffset == target) {
                panState.targetOffset = null
            }
            if (panState.job === job) {
                panState.job = null
            }
        }
    }
    return true
}
