package org.skepsun.kototoro.reader.ui.colorfilter

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Precision
import com.kyant.shapes.Capsule
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.reader.image.ReaderScaledBitmapCache
import org.skepsun.kototoro.reader.image.ReaderScalingConfig
import org.skepsun.kototoro.reader.image.drawScaledReaderImage
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionGroup
import org.skepsun.kototoro.reader.ui.compose.toComposeColorFilter
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private const val DEFAULT_COMPARISON_SPLIT = 0.5f
private const val KEYBOARD_SPLIT_STEP = 0.05f
private const val PREVIEW_MAX_DECODE_PX = 1600
private val COMPARISON_CELL_GUTTER = 8.dp
private val COMPARISON_DIVIDER_HIT_WIDTH = 44.dp

@Composable
internal fun ReaderColorCorrectionEditor(
    originalPreviewModel: Any?,
    processedPreviewModel: Any? = originalPreviewModel,
    colorFilter: ReaderColorFilter?,
    isLoading: Boolean,
    onColorFilterChange: (ReaderColorFilter?) -> Unit,
    onReset: () -> Unit,
    comparisonMode: ReaderComparisonMode = ReaderComparisonMode.AUTO,
    onComparisonModeChanged: (ReaderComparisonMode) -> Unit = {},
    standaloneWindow: Boolean = false,
    authoritativeSourceSize: IntSize? = null,
    imageLoader: ImageLoader? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        ReaderOptionGroup {
            ReaderImageComparisonPreview(
                originalPreviewModel = originalPreviewModel,
                processedPreviewModel = processedPreviewModel,
                colorFilter = colorFilter,
                isLoading = isLoading,
                comparisonMode = comparisonMode,
                onComparisonModeChanged = onComparisonModeChanged,
                standaloneWindow = standaloneWindow,
                authoritativeSourceSize = authoritativeSourceSize,
                imageLoader = imageLoader,
                modifier = Modifier.padding(10.dp),
            )
        }
        ReaderColorCorrectionControls(
            colorFilter = colorFilter,
            isLoading = isLoading,
            onColorFilterChange = onColorFilterChange,
            onReset = onReset,
        )
    }
}

@Composable
internal fun ReaderColorCorrectionControls(
    colorFilter: ReaderColorFilter?,
    isLoading: Boolean,
    onColorFilterChange: (ReaderColorFilter?) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ReaderColorCorrectionControls(
        colorFilter = colorFilter,
        isLoading = isLoading,
        onColorFilterChange = onColorFilterChange,
        onReset = onReset,
        labels = rememberReaderColorCorrectionLabels(),
        modifier = modifier,
    )
}

/** Android's strings for the shared colour-correction controls. */
@Composable
internal fun rememberReaderColorCorrectionLabels() = ReaderColorCorrectionLabels(
    title = stringResource(R.string.color_correction),
    reset = stringResource(R.string.reset),
    invert = stringResource(R.string.invert_colors),
    grayscale = stringResource(R.string.grayscale),
    brightness = stringResource(R.string.brightness),
    contrast = stringResource(R.string.contrast),
    bookEffect = stringResource(R.string.book_effect),
)

/**
 * Full-page Original / Result comparison supporting **Auto**, **Slider** and **Side by side**
 * modes plus a full-screen 1:1 **Inspect** view.
 *
 * The image is decoded once per source model; adjusting the divider or colour correction
 * reuses the decoded painter and applies only draw-phase clipping and [ColorFilter].
 */
@Composable
internal fun ReaderImageComparisonPreview(
    originalPreviewModel: Any?,
    processedPreviewModel: Any?,
    colorFilter: ReaderColorFilter?,
    isLoading: Boolean,
    comparisonMode: ReaderComparisonMode = ReaderComparisonMode.AUTO,
    onComparisonModeChanged: (ReaderComparisonMode) -> Unit = {},
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    standaloneWindow: Boolean = false,
    fillAvailableHeight: Boolean = false,
    authoritativeSourceSize: IntSize? = null,
    imageLoader: ImageLoader? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolvedImageLoader = imageLoader ?: SingletonImageLoader.get(context)
    val effectiveProcessedModel = processedPreviewModel ?: originalPreviewModel
    val reuseSamePainter = originalPreviewModel != null && effectiveProcessedModel == originalPreviewModel

    val originalRequest = remember(context, originalPreviewModel) {
        originalPreviewModel?.let { model ->
            ImageRequest.Builder(context)
                .data(model)
                .size(PREVIEW_MAX_DECODE_PX, PREVIEW_MAX_DECODE_PX)
                .precision(Precision.INEXACT)
                .build()
        }
    }
    val processedRequest = remember(context, effectiveProcessedModel, reuseSamePainter) {
        if (reuseSamePainter) {
            null
        } else {
            effectiveProcessedModel?.let { model ->
                ImageRequest.Builder(context)
                    .data(model)
                    .size(PREVIEW_MAX_DECODE_PX, PREVIEW_MAX_DECODE_PX)
                    .precision(Precision.INEXACT)
                    .build()
            }
        }
    }

    val originalPainter = rememberAsyncImagePainter(
        model = originalRequest,
        imageLoader = resolvedImageLoader,
    )
    val processedPainter = if (reuseSamePainter) {
        originalPainter
    } else {
        rememberAsyncImagePainter(
            model = processedRequest,
            imageLoader = resolvedImageLoader,
        )
    }

    val originalState by originalPainter.state.collectAsState()
    val processedState by processedPainter.state.collectAsState()
    val processedBitmap = remember(scalingConfig.isDefault, reuseSamePainter, originalState, processedState) {
        if (scalingConfig.isDefault) {
            null
        } else {
            val state = if (reuseSamePainter) originalState else processedState
            state.extractImageBitmap()
        }
    }
    val originalLoading = originalPreviewModel != null && originalState is AsyncImagePainter.State.Loading
    val processedLoading = !reuseSamePainter && effectiveProcessedModel != null &&
        processedState is AsyncImagePainter.State.Loading
    val painterLoading = originalLoading || processedLoading
    val originalMissing = originalPreviewModel == null || originalState is AsyncImagePainter.State.Error
    val processedMissing = effectiveProcessedModel == null ||
        (!reuseSamePainter && processedState is AsyncImagePainter.State.Error) ||
        (reuseSamePainter && originalMissing)
    val bothUnavailable = originalMissing && processedMissing
    val isOriginalUnavailable = originalMissing && !originalLoading && !processedMissing

    val intrinsicSize = originalPainter.intrinsicSize.takeIf {
        !originalMissing && it != Size.Unspecified && it.width > 0f && it.height > 0f
    } ?: processedPainter.intrinsicSize
    val imageAspectRatio = if (
        intrinsicSize != Size.Unspecified &&
        intrinsicSize.width > 0f &&
        intrinsicSize.height > 0f
    ) {
        intrinsicSize.width / intrinsicSize.height
    } else {
        null
    }

    var splitFraction by rememberSaveable(
        originalPreviewModel?.toString() ?: effectiveProcessedModel?.toString(),
    ) {
        mutableFloatStateOf(DEFAULT_COMPARISON_SPLIT)
    }
    var inspectVisible by rememberSaveable { mutableStateOf(false) }

    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val previewHeight = remember(screenHeightDp, standaloneWindow) {
        val fraction = if (standaloneWindow) 0.45f else 0.29f
        val minHeight = if (standaloneWindow) 260.dp else 210.dp
        val maxHeight = if (standaloneWindow) 480.dp else 340.dp
        (screenHeightDp * fraction).coerceIn(minHeight, maxHeight)
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val useBoundedHeight = fillAvailableHeight || constraints.hasBoundedHeight
        ReaderImageComparisonSurface(
            originalPainter = originalPainter,
            processedPainter = processedPainter,
            intrinsicSize = intrinsicSize,
            imageAspectRatio = imageAspectRatio,
            colorFilter = colorFilter,
            isLoading = isLoading || painterLoading,
            isUnavailable = bothUnavailable && !isLoading && !painterLoading,
            isOriginalUnavailable = isOriginalUnavailable,
            comparisonMode = comparisonMode,
            onComparisonModeChanged = onComparisonModeChanged,
            splitFraction = splitFraction,
            onSplitFractionChanged = { splitFraction = it.coerceIn(0f, 1f) },
            onInspectClick = { if (!bothUnavailable) inspectVisible = true },
            previewHeight = if (useBoundedHeight) null else previewHeight,
            scalingConfig = scalingConfig,
            processedBitmap = processedBitmap,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (inspectVisible && !bothUnavailable) {
        ReaderComparisonInspectDialog(
            originalModel = originalPreviewModel,
            processedModel = effectiveProcessedModel,
            fallbackOriginalPainter = originalPainter,
            fallbackProcessedPainter = processedPainter,
            fallbackProcessedBitmap = processedBitmap,
            authoritativeSourceSize = authoritativeSourceSize,
            imageLoader = resolvedImageLoader,
            colorFilter = colorFilter,
            scalingConfig = scalingConfig,
            initialSplitFraction = splitFraction,
            onSplitFractionChanged = { splitFraction = it.coerceIn(0f, 1f) },
            onDismiss = { inspectVisible = false },
        )
    }
}

/**
 * Pure presentation layer accepting already-prepared [Painter]s so tests can exercise exact
 * alignment, 4-corner visibility, inversion isolation and zero-reload dragging with synthetic
 * test images without requiring a network or Coil loader.
 */
@Composable
internal fun ReaderImageComparisonSurface(
    originalPainter: Painter,
    processedPainter: Painter,
    intrinsicSize: Size,
    imageAspectRatio: Float?,
    colorFilter: ReaderColorFilter?,
    isLoading: Boolean,
    isUnavailable: Boolean,
    comparisonMode: ReaderComparisonMode,
    onComparisonModeChanged: (ReaderComparisonMode) -> Unit,
    splitFraction: Float,
    onSplitFractionChanged: (Float) -> Unit,
    onInspectClick: () -> Unit,
    previewHeight: Dp?,
    isOriginalUnavailable: Boolean = false,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    processedBitmap: ImageBitmap? = null,
    modifier: Modifier = Modifier,
) {
    val originalLabel = stringResource(R.string.image_post_processing_original)
    val resultLabel = stringResource(R.string.image_post_processing_result)
    val composeColorFilter = remember(colorFilter) { colorFilter.toComposeColorFilter() }
    val previewScope = rememberCoroutineScope()
    val scaledCache = remember(previewScope, scalingConfig.isDefault) {
        if (scalingConfig.isDefault) null else ReaderScaledBitmapCache(previewScope)
    }
    val scaledCacheRevisionState = scaledCache?.revision?.collectAsState()
    DisposableEffect(scaledCache) {
        onDispose { scaledCache?.clear() }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .then(if (previewHeight == null) Modifier.fillMaxHeight() else Modifier)
            .testTag("reader-comparison-root"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ComparisonModeSelector(
                selected = comparisonMode,
                onSelected = onComparisonModeChanged,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = onInspectClick,
                enabled = !isUnavailable && !isLoading,
                shape = Capsule(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .testTag("reader-comparison-inspect-button"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.ZoomIn,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_comparison_inspect),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (previewHeight != null) {
                        Modifier.height(previewHeight)
                    } else {
                        Modifier.weight(1f).heightIn(min = 240.dp)
                    },
                ),
        ) {
            val effectiveMode = resolveEffectiveComparisonMode(
                requested = comparisonMode,
                availableWidthDp = maxWidth.value,
                availableHeightDp = maxHeight.value,
                imageAspectRatio = imageAspectRatio,
                gutterDp = COMPARISON_CELL_GUTTER.value,
            )

            if (isUnavailable) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Text(
                            text = stringResource(R.string.reader_comparison_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("reader-comparison-unavailable"),
                        )
                    }
                }
            } else {
                when (effectiveMode) {
                    EffectiveComparisonMode.SLIDER -> {
                        SliderComparisonCanvas(
                            originalPainter = originalPainter,
                            processedPainter = processedPainter,
                            processedBitmap = processedBitmap,
                            scalingConfig = scalingConfig,
                            scaledCache = scaledCache,
                            scaledCacheRevisionState = scaledCacheRevisionState,
                            intrinsicSize = intrinsicSize,
                            resultColorFilter = composeColorFilter,
                            originalLabel = originalLabel,
                            resultLabel = resultLabel,
                            isOriginalUnavailable = isOriginalUnavailable,
                            splitFraction = splitFraction,
                            onSplitFractionChanged = onSplitFractionChanged,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("reader-comparison-slider"),
                        )
                    }
                    EffectiveComparisonMode.SIDE_BY_SIDE -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(COMPARISON_CELL_GUTTER),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("reader-comparison-side-by-side"),
                        ) {
                            FitComparisonCell(
                                painter = originalPainter,
                                label = originalLabel,
                                colorFilter = null,
                                tag = "reader-comparison-cell-original",
                                unavailableMessage = if (isOriginalUnavailable) {
                                    stringResource(R.string.reader_comparison_original_unavailable)
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            FitComparisonCell(
                                painter = processedPainter,
                                bitmap = processedBitmap,
                                scalingConfig = scalingConfig,
                                scaledCache = scaledCache,
                                scaledCacheRevisionState = scaledCacheRevisionState,
                                label = resultLabel,
                                colorFilter = composeColorFilter,
                                tag = "reader-comparison-cell-result",
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    }
                }
            }

            if (isLoading) {
                KototoroLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun ComparisonModeSelector(
    selected: ReaderComparisonMode,
    onSelected: (ReaderComparisonMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = listOf(
        ReaderComparisonMode.AUTO to stringResource(R.string.reader_comparison_mode_auto),
        ReaderComparisonMode.SLIDER to stringResource(R.string.reader_comparison_mode_slider),
        ReaderComparisonMode.SIDE_BY_SIDE to stringResource(R.string.reader_comparison_mode_side_by_side),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .clip(Capsule())
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .selectableGroup()
            .padding(2.dp),
    ) {
        entries.forEach { (mode, label) ->
            val isSelected = mode == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp)
                    .clip(Capsule())
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton) { onSelected(mode) }
                    .testTag("reader-comparison-mode:${mode.name}")
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FitComparisonCell(
    painter: Painter,
    label: String,
    colorFilter: androidx.compose.ui.graphics.ColorFilter?,
    tag: String,
    unavailableMessage: String? = null,
    bitmap: ImageBitmap? = null,
    scalingConfig: ReaderScalingConfig = ReaderScalingConfig.Default,
    scaledCache: ReaderScaledBitmapCache? = null,
    scaledCacheRevisionState: State<Long>? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.testTag(tag),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(shape),
        ) {
            if (unavailableMessage != null) {
                Text(
                    text = unavailableMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .testTag("reader-comparison-original-unavailable"),
                )
            } else if (!scalingConfig.isDefault && bitmap != null && scaledCache != null) {
                ScaledFitResultImage(
                    bitmap = bitmap,
                    colorFilter = colorFilter,
                    scalingConfig = scalingConfig,
                    scaledCache = scaledCache,
                    scaledCacheRevisionState = scaledCacheRevisionState,
                    isInteracting = false,
                    canvasScale = 1f,
                    contentDescription = label,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Image(
                    painter = painter,
                    contentDescription = label,
                    contentScale = ContentScale.Fit,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            ComparisonCornerBadge(
                text = label,
                onClick = null,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
            )
        }
    }
}

@Composable
private fun SliderComparisonCanvas(
    originalPainter: Painter,
    processedPainter: Painter,
    processedBitmap: ImageBitmap?,
    scalingConfig: ReaderScalingConfig,
    scaledCache: ReaderScaledBitmapCache?,
    scaledCacheRevisionState: State<Long>?,
    intrinsicSize: Size,
    resultColorFilter: androidx.compose.ui.graphics.ColorFilter?,
    originalLabel: String,
    resultLabel: String,
    isOriginalUnavailable: Boolean = false,
    splitFraction: Float,
    onSplitFractionChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val dividerDescription = stringResource(R.string.reader_comparison_divider_a11y)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val clampedSplit = splitFraction.coerceIn(0f, 1f)
    val percent = (clampedSplit * 100f).roundToInt()

    val fitRect = remember(boxSize, intrinsicSize) {
        if (boxSize.width > 0 && boxSize.height > 0 &&
            intrinsicSize != Size.Unspecified &&
            intrinsicSize.width > 0f &&
            intrinsicSize.height > 0f
        ) {
            computeFitImageRect(
                containerWidth = boxSize.width.toFloat(),
                containerHeight = boxSize.height.toFloat(),
                imageWidth = intrinsicSize.width,
                imageHeight = intrinsicSize.height,
            )
        } else {
            FitImageRect(0f, 0f, boxSize.width.toFloat(), boxSize.height.toFloat())
        }
    }
    val splitX = if (fitRect.width > 0f) {
        fitRect.left + fitRect.width * clampedSplit
    } else {
        boxSize.width * clampedSplit
    }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .onSizeChanged { boxSize = it }
            .semantics(mergeDescendants = false) {
                contentDescription = dividerDescription
                stateDescription = "$percent%"
                progressBarRangeInfo = ProgressBarRangeInfo(clampedSplit, 0f..1f)
                setProgress { target ->
                    onSplitFractionChanged(target.coerceIn(0f, 1f))
                    true
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSplitFractionChanged((clampedSplit - KEYBOARD_SPLIT_STEP).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight -> {
                        onSplitFractionChanged((clampedSplit + KEYBOARD_SPLIT_STEP).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                // Horizontal-only drag lock: once horizontal movement exceeds vertical movement
                // past touchSlop, consume pointer changes so neither the bottom sheet nor a
                // horizontal pager steals the gesture.
                .pointerInput(fitRect, touchSlop) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDx = 0f
                        var totalDy = 0f
                        var lockedHorizontal = false
                        var rejectedVertical = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            if (!lockedHorizontal && !rejectedVertical) {
                                totalDx += delta.x
                                totalDy += delta.y
                                val absX = abs(totalDx)
                                val absY = abs(totalDy)
                                if (absX > touchSlop && absX >= absY) {
                                    lockedHorizontal = true
                                } else if (absY > touchSlop && absY > absX) {
                                    rejectedVertical = true
                                }
                            }
                            if (lockedHorizontal) {
                                change.consume()
                                val spanLeft = if (fitRect.width > 0f) fitRect.left else 0f
                                val spanWidth = if (fitRect.width > 0f) fitRect.width else size.width.toFloat()
                                if (spanWidth > 0f) {
                                    val next = ((change.position.x - spanLeft) / spanWidth).coerceIn(0f, 1f)
                                    onSplitFractionChanged(next)
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { onSplitFractionChanged(DEFAULT_COMPARISON_SPLIT) },
                    )
                },
        ) {
            // Original layer: full page fitted at exact natural aspect ratio, or explicit
            // unavailable notice when the source file was evicted while the enhanced output remains.
            if (isOriginalUnavailable) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithContent {
                            clipRect(right = splitX.coerceIn(0f, size.width)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .testTag("reader-comparison-layer-original"),
                ) {
                    Text(
                        text = stringResource(R.string.reader_comparison_original_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .testTag("reader-comparison-original-unavailable"),
                    )
                }
            } else {
                Image(
                    painter = originalPainter,
                    contentDescription = originalLabel,
                    contentScale = ContentScale.Fit,
                    colorFilter = null,
                    modifier = Modifier
                        .matchParentSize()
                        .testTag("reader-comparison-layer-original"),
                )
            }
            // Result layer: exact same bounds and scale, clipped strictly at splitX so moving the
            // divider reveals Result without moving or resizing a single pixel of the artwork.
            if (!scalingConfig.isDefault && processedBitmap != null && scaledCache != null) {
                ScaledFitResultImage(
                    bitmap = processedBitmap,
                    colorFilter = resultColorFilter,
                    scalingConfig = scalingConfig,
                    scaledCache = scaledCache,
                    scaledCacheRevisionState = scaledCacheRevisionState,
                    isInteracting = false,
                    canvasScale = 1f,
                    contentDescription = resultLabel,
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithContent {
                            clipRect(left = splitX.coerceIn(0f, size.width)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .testTag("reader-comparison-layer-result"),
                )
            } else {
                Image(
                    painter = processedPainter,
                    contentDescription = resultLabel,
                    contentScale = ContentScale.Fit,
                    colorFilter = resultColorFilter,
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithContent {
                            clipRect(left = splitX.coerceIn(0f, size.width)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .testTag("reader-comparison-layer-result"),
                )
            }

            // Vertical divider line + circular drag handle.
            // Uses physical AbsoluteAlignment.TopLeft + absoluteOffset so the visual divider and
            // touch/clip coordinates always share the exact same physical X origin in both LTR & RTL.
            val density = LocalDensity.current
            if (boxSize.width > 0 && boxSize.height > 0) {
                val handleOffsetX = (splitX - with(density) { COMPARISON_DIVIDER_HIT_WIDTH.toPx() } / 2f)
                    .roundToInt()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset { IntOffset(handleOffsetX, 0) }
                        .width(COMPARISON_DIVIDER_HIT_WIDTH)
                        .fillMaxHeight()
                        .testTag("reader-comparison-divider-handle"),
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
                        shadowElevation = 3.dp,
                        modifier = Modifier.size(28.dp),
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

            // Endpoint chips sit on physical left (Original) and physical right (Result) to match
            // the physical wipe regions regardless of app layout direction.
            ComparisonCornerBadge(
                text = originalLabel,
                active = clampedSplit >= 0.99f,
                onClick = { onSplitFractionChanged(1f) },
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .padding(8.dp)
                    .testTag("reader-comparison-badge-original"),
            )
            ComparisonCornerBadge(
                text = resultLabel,
                active = clampedSplit <= 0.01f,
                onClick = { onSplitFractionChanged(0f) },
                modifier = Modifier
                    .align(AbsoluteAlignment.TopRight)
                    .padding(8.dp)
                    .testTag("reader-comparison-badge-result"),
            )
        }
    }
}

@Composable
internal fun ComparisonCornerBadge(
    text: String,
    active: Boolean = false,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val bg = if (active) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)
    }
    val fg = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = bg,
        modifier = modifier.then(
            if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

internal fun AsyncImagePainter.State.extractImageBitmap(): ImageBitmap? {
    val success = this as? AsyncImagePainter.State.Success ?: return null
    val bmp = (success.result.image as? BitmapImage)?.bitmap ?: return null
    if (bmp.isRecycled) return null
    return bmp.asImageBitmap()
}

@Composable
internal fun ScaledFitResultImage(
    bitmap: ImageBitmap,
    colorFilter: androidx.compose.ui.graphics.ColorFilter?,
    scalingConfig: ReaderScalingConfig,
    scaledCache: ReaderScaledBitmapCache,
    scaledCacheRevisionState: State<Long>?,
    isInteracting: Boolean,
    canvasScale: Float,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val drawingView = LocalView.current
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            role = Role.Image
        }
    } else {
        Modifier
    }
    Canvas(modifier = modifier.then(semanticsModifier)) {
        scaledCache.beginDraw(drawingView.drawingTime)
        @Suppress("UNUSED_EXPRESSION")
        scaledCacheRevisionState?.value
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val fit = computeFitImageRect(
            containerWidth = size.width,
            containerHeight = size.height,
            imageWidth = bitmap.width.toFloat(),
            imageHeight = bitmap.height.toFloat(),
        )
        val dstW = fit.width.roundToInt().coerceAtLeast(1)
        val dstH = fit.height.roundToInt().coerceAtLeast(1)
        drawScaledReaderImage(
            image = bitmap,
            dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
            dstSize = IntSize(dstW, dstH),
            colorFilter = colorFilter,
            scalingConfig = scalingConfig,
            scaledCache = scaledCache,
            isInteracting = isInteracting,
            canvasScale = canvasScale,
        )
    }
}
