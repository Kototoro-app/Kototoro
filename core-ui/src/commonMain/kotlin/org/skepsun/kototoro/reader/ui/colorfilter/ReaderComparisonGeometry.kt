package org.skepsun.kototoro.reader.ui.colorfilter

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** User-selectable Original / Result preview layout mode. */
enum class ReaderComparisonMode {
    AUTO,
    SLIDER,
    SIDE_BY_SIDE,
}

/** Concrete layout rendered for the Original / Result preview after applying window geometry. */
enum class EffectiveComparisonMode {
    SLIDER,
    SIDE_BY_SIDE,
}

/** Fitted image rectangle inside a preview viewport (pixels or Dp, matching the caller's units). */
data class FitImageRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/**
 * Resolves [ReaderComparisonMode.AUTO] from the actual usable preview width and height (after
 * controls, padding and any hinge) and the optional source aspect ratio (`width / height`).
 *
 * Narrow layouts (e.g. Fold cover display or split-screen) favour [EffectiveComparisonMode.SLIDER]
 * so the whole page stays legible. Wide layouts use [EffectiveComparisonMode.SIDE_BY_SIDE] when
 * two equal cells separated by [gutterDp] remain wide enough for comfortable comparison.
 */
fun resolveEffectiveComparisonMode(
    requested: ReaderComparisonMode,
    availableWidthDp: Float,
    availableHeightDp: Float,
    imageAspectRatio: Float? = null,
    gutterDp: Float = 8f,
): EffectiveComparisonMode = when (requested) {
    ReaderComparisonMode.SLIDER -> EffectiveComparisonMode.SLIDER
    ReaderComparisonMode.SIDE_BY_SIDE -> EffectiveComparisonMode.SIDE_BY_SIDE
    ReaderComparisonMode.AUTO -> {
        val cellWidthDp = (availableWidthDp - gutterDp) / 2f
        val wideSpread = imageAspectRatio != null && imageAspectRatio.isFinite() && imageAspectRatio > 1.35f
        val minCellWidthDp = if (wideSpread) 310f else 220f
        if (cellWidthDp >= minCellWidthDp && availableHeightDp >= 180f) {
            EffectiveComparisonMode.SIDE_BY_SIDE
        } else {
            EffectiveComparisonMode.SLIDER
        }
    }
}

/**
 * Computes the centered `ContentScale.Fit` rectangle that displays the entire image within
 * `[containerWidth, containerHeight]` at its natural aspect ratio, allowing empty margins.
 */
fun computeFitImageRect(
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): FitImageRect {
    if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return FitImageRect(0f, 0f, containerWidth.coerceAtLeast(0f), containerHeight.coerceAtLeast(0f))
    }
    val scale = min(containerWidth / imageWidth, containerHeight / imageHeight)
    val fittedWidth = imageWidth * scale
    val fittedHeight = imageHeight * scale
    val left = (containerWidth - fittedWidth) / 2f
    val top = (containerHeight - fittedHeight) / 2f
    return FitImageRect(left = left, top = top, width = fittedWidth, height = fittedHeight)
}

/**
 * Whether the Display tab should arrange the comparison preview and colour controls side by side
 * in two panes. Only enabled when both panes have comfortable width and height, and when the
 * preview is using Slider mode (Side-by-side comparison benefits from full sheet width above the
 * controls so both full-page cells stay tall and wide).
 */
fun shouldUseTwoPaneDisplayLayout(
    availableWidthDp: Float,
    availableHeightDp: Float,
    effectiveComparisonMode: EffectiveComparisonMode,
): Boolean = effectiveComparisonMode == EffectiveComparisonMode.SLIDER &&
    availableWidthDp >= 600f &&
    availableHeightDp >= 420f

const val MIN_INSPECT_ZOOM_SCALE = 0.02f
const val MAX_INSPECT_ZOOM_SCALE = 64f

/**
 * Computes the exact, unclamped zoom factor relative to Fit (`1.0f`) that renders a source image
 * at native `1:1` physical pixels (`sourceWidthPx / fitWidthPx`). Small sources whose Fit width
 * exceeds their native width return a factor `< 1f` (e.g. `600 / 1080 = 0.556f`); tall webtoon
 * strips return a factor `> 8f` (e.g. `1000 / 100 = 10.0f`).
 */
fun computeInspectNativeScale(
    sourceWidthPx: Float,
    fitWidthPx: Float,
): Float? {
    if (!sourceWidthPx.isFinite() || !fitWidthPx.isFinite() || sourceWidthPx <= 0f || fitWidthPx <= 0f) {
        return null
    }
    return sourceWidthPx / fitWidthPx
}

/**
 * Interactive zoom envelope `(minScale, maxScale)` that accommodates both Fit (`1f`) and
 * [nativeScale] when within hardware-safe limits.
 */
fun computeInspectZoomBounds(nativeScale: Float?): Pair<Float, Float> {
    val safeNative = nativeScale?.takeIf { it.isFinite() && it > 0f }
    val minScale = min(1f, (safeNative ?: 1f).coerceAtLeast(MIN_INSPECT_ZOOM_SCALE))
    val maxScale = max(6f, (safeNative ?: 2f) * 2f).coerceAtMost(MAX_INSPECT_ZOOM_SCALE)
    return minScale to maxScale
}

/** Whether [zoomScale] (relative to Fit) matches the unclamped [nativeScale]. */
fun isInspectAtNativeScale(
    zoomScale: Float,
    nativeScale: Float,
    tolerance: Float = 0.02f,
): Boolean {
    if (!zoomScale.isFinite() || !nativeScale.isFinite() || zoomScale <= 0f || nativeScale <= 0f) {
        return false
    }
    return abs(zoomScale - nativeScale) <= tolerance * max(1f, nativeScale)
}

/**
 * Whether the inspect view is genuinely displaying `1:1` native pixels: both the drawn zoom matches
 * `100%` of the unclamped source width AND native-resolution pixels (full native bitmap or native
 * `inSampleSize = 1` visible region) are loaded rather than a downsampled preview.
 */
fun isInspectTrueNative(
    zoomScale: Float,
    nativeScale: Float?,
    fitWidthPx: Float,
    sourceWidthPx: Float,
    isNativeResolutionLoaded: Boolean,
): Boolean {
    if (!isNativeResolutionLoaded || nativeScale == null) return false
    if (!isInspectAtNativeScale(zoomScale, nativeScale)) return false
    return computeInspectNativePercent(fitWidthPx, zoomScale, sourceWidthPx) == 100
}

/**
 * Target zoom factor for the Fit / 1:1 toggle button.
 * Always toggles explicitly between Fit (`1f`) and the reachable [nativeScale] whether
 * [nativeScale] is `< 1f` or `> 1f`.
 */
fun resolveInspectToggleTargetScale(
    zoomScale: Float,
    nativeScale: Float,
    minZoomScale: Float = MIN_INSPECT_ZOOM_SCALE,
    maxZoomScale: Float = MAX_INSPECT_ZOOM_SCALE,
): Float {
    val reachableNative = nativeScale.coerceIn(minZoomScale, maxZoomScale)
    return if (isInspectAtNativeScale(zoomScale, reachableNative)) 1f else reachableNative
}

/**
 * Computes the rounded percentage of native source pixels currently drawn (`100` == `1:1` native).
 */
fun computeInspectNativePercent(
    fitWidthPx: Float,
    zoomScale: Float,
    sourceWidthPx: Float,
): Int? {
    if (!fitWidthPx.isFinite() || !zoomScale.isFinite() || !sourceWidthPx.isFinite() ||
        fitWidthPx <= 0f || zoomScale <= 0f || sourceWidthPx <= 0f
    ) {
        return null
    }
    return ((fitWidthPx * zoomScale / sourceWidthPx) * 100f).roundToInt().coerceAtLeast(1)
}

/**
 * Maximum symmetric pan offsets `(maxX, maxY)` so the scaled fitted image can pan to its edges
 * without drifting off-center when smaller than the viewport (e.g. `1:1` on a small image).
 */
fun computeInspectPanBounds(
    fitWidthPx: Float,
    fitHeightPx: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    zoomScale: Float,
): Pair<Float, Float> {
    val maxX = ((fitWidthPx * zoomScale - viewportWidthPx) / 2f).coerceAtLeast(0f)
    val maxY = ((fitHeightPx * zoomScale - viewportHeightPx) / 2f).coerceAtLeast(0f)
    return maxX to maxY
}

/**
 * Source-pixel sub-rectangle currently visible in the inspect viewport together with its exact
 * screen-space placement, used to overlay native `inSampleSize = 1` tiles for large (>4096 px)
 * images without decoding the entire strip into a single bitmap.
 */
data class InspectSourceRegion(
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int,
    val screenLeftPx: Float,
    val screenTopPx: Float,
    val screenWidthPx: Float,
    val screenHeightPx: Float,
) {
    val widthPx: Int get() = (rightPx - leftPx).coerceAtLeast(0)
    val heightPx: Int get() = (bottomPx - topPx).coerceAtLeast(0)
}

fun computeInspectVisibleSourceRegion(
    sourceWidthPx: Int,
    sourceHeightPx: Int,
    fitRect: FitImageRect,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    zoomScale: Float,
    panOffsetX: Float,
    panOffsetY: Float,
    padSourcePx: Int = 2,
): InspectSourceRegion? {
    if (sourceWidthPx <= 0 || sourceHeightPx <= 0 ||
        fitRect.width <= 0f || fitRect.height <= 0f ||
        viewportWidthPx <= 0f || viewportHeightPx <= 0f ||
        !zoomScale.isFinite() || zoomScale <= 0f
    ) {
        return null
    }
    val scaledW = fitRect.width * zoomScale
    val scaledH = fitRect.height * zoomScale
    val imgLeft = viewportWidthPx / 2f - scaledW / 2f + panOffsetX
    val imgTop = viewportHeightPx / 2f - scaledH / 2f + panOffsetY
    val imgRight = imgLeft + scaledW
    val imgBottom = imgTop + scaledH

    val visLeft = max(0f, imgLeft)
    val visTop = max(0f, imgTop)
    val visRight = min(viewportWidthPx, imgRight)
    val visBottom = min(viewportHeightPx, imgBottom)
    if (visRight <= visLeft || visBottom <= visTop) return null

    val rawLeft = floor(((visLeft - imgLeft) / scaledW) * sourceWidthPx).toInt() - padSourcePx
    val rawTop = floor(((visTop - imgTop) / scaledH) * sourceHeightPx).toInt() - padSourcePx
    val rawRight = ceil(((visRight - imgLeft) / scaledW) * sourceWidthPx).toInt() + padSourcePx
    val rawBottom = ceil(((visBottom - imgTop) / scaledH) * sourceHeightPx).toInt() + padSourcePx

    val leftPx = rawLeft.coerceIn(0, sourceWidthPx - 1)
    val topPx = rawTop.coerceIn(0, sourceHeightPx - 1)
    val rightPx = rawRight.coerceIn(leftPx + 1, sourceWidthPx)
    val bottomPx = rawBottom.coerceIn(topPx + 1, sourceHeightPx)

    val screenLeftPx = imgLeft + (leftPx.toFloat() / sourceWidthPx.toFloat()) * scaledW
    val screenTopPx = imgTop + (topPx.toFloat() / sourceHeightPx.toFloat()) * scaledH
    val screenWidthPx = ((rightPx - leftPx).toFloat() / sourceWidthPx.toFloat()) * scaledW
    val screenHeightPx = ((bottomPx - topPx).toFloat() / sourceHeightPx.toFloat()) * scaledH

    return InspectSourceRegion(
        leftPx = leftPx,
        topPx = topPx,
        rightPx = rightPx,
        bottomPx = bottomPx,
        screenLeftPx = screenLeftPx,
        screenTopPx = screenTopPx,
        screenWidthPx = screenWidthPx,
        screenHeightPx = screenHeightPx,
    )
}

/** Quiet period after the last pan/zoom change before a native region decode is started. */
const val INSPECT_REGION_DECODE_SETTLE_MS = 120L

/**
 * Fraction of the native `1:1` scale from which native region decoding is worth it. Below it the
 * screen shows fewer pixels than the source holds, so the downsampled preview is the faithful image
 * and a full-resolution region drawn smaller would only add aliasing and moiré.
 */
const val INSPECT_REGION_DECODE_MIN_NATIVE_FRACTION = 0.9f

/** Whether the drawn [zoomScale] is close enough to (or beyond) [nativeScale] to need native pixels. */
fun shouldDecodeInspectNativeRegion(zoomScale: Float, nativeScale: Float?): Boolean {
    if (nativeScale == null || !nativeScale.isFinite() || nativeScale <= 0f) return false
    if (!zoomScale.isFinite() || zoomScale <= 0f) return false
    return zoomScale >= nativeScale * INSPECT_REGION_DECODE_MIN_NATIVE_FRACTION ||
        isInspectAtNativeScale(zoomScale, nativeScale)
}

/**
 * The source region to hand to the native region decoder, or `null` when nothing should be decoded:
 * while a pan/zoom gesture is in progress, or when the view is below the native decode threshold.
 */
fun resolveInspectDecodeRegion(
    visibleRegion: InspectSourceRegion?,
    isGestureActive: Boolean,
    zoomScale: Float,
    nativeScale: Float?,
): InspectSourceRegion? = visibleRegion?.takeIf {
    !isGestureActive && shouldDecodeInspectNativeRegion(zoomScale, nativeScale)
}

/**
 * Native overlays are drawn nearest-neighbour only when magnified to at least `1:1`, so pixels stay
 * crisp; when drawn slightly smaller they need filtering to avoid aliasing.
 */
fun shouldUseNearestNeighbourForInspectOverlay(zoomScale: Float, nativeScale: Float?): Boolean {
    if (nativeScale == null || !nativeScale.isFinite() || nativeScale <= 0f) return false
    return zoomScale >= nativeScale || isInspectAtNativeScale(zoomScale, nativeScale)
}
