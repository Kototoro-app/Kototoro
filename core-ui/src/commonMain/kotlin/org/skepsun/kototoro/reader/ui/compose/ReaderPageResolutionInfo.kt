package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

/**
 * Resolution and projection metrics for the active page currently drawn in the reading surface.
 * All dimensions are in physical pixels (not Dp) and describe the manga page behind the menu,
 * never a smaller preview thumbnail inside the settings panel.
 */
@Immutable
data class ReaderPageResolutionInfo(
    val pageKey: Long? = null,
    /** Oriented source image dimensions before cropping, splitting or enhancement; null if still pending or unavailable. */
    val originalWidthPx: Int? = null,
    val originalHeightPx: Int? = null,
    /** True when a completed source-dimension lookup could not read the original image (e.g. evicted or unreadable). */
    val isOriginalUnavailable: Boolean = false,
    /** Source region fed to the renderer when cropping or splitting is active; null when untouched. */
    val regionWidthPx: Int? = null,
    val regionHeightPx: Int? = null,
    /** Projected drawing rectangle of the page on the reading surface at current zoom, before viewport clipping. */
    val displayedWidthPx: Int? = null,
    val displayedHeightPx: Int? = null,
    val isCropped: Boolean = false,
    val isSplit: Boolean = false,
    /** Optional split/spread position label (e.g. "Left", "Right") when two pages are visible together. */
    val pageLabel: String? = null,
    /** Companion page in a double-page spread, if any. */
    val secondaryPage: ReaderPageResolutionInfo? = null,
    /** Diagnostic decoded bitmap/tile width & renderer name (optional). */
    val decodedWidthPx: Int? = null,
    val decodedHeightPx: Int? = null,
    val rendererName: String? = null,
) {
    val hasOriginalDimensions: Boolean
        get() = (originalWidthPx ?: 0) > 0 && (originalHeightPx ?: 0) > 0

    val hasDisplayedDimensions: Boolean
        get() = (displayedWidthPx ?: 0) > 0 && (displayedHeightPx ?: 0) > 0

    val hasDistinctRegion: Boolean
        get() = (isCropped || isSplit) &&
            (regionWidthPx ?: 0) > 0 &&
            (regionHeightPx ?: 0) > 0 &&
            (regionWidthPx != originalWidthPx || regionHeightPx != originalHeightPx)
}

/**
 * Computes the rounded display scale percentage (`displayedWidth / denominatorWidth * 100`).
 * For cropped or split pages, uses the cropped/split region width as the denominator; otherwise
 * uses the full oriented original width. Returns null when either dimension is unavailable.
 */
fun resolveDisplayedScalePercent(info: ReaderPageResolutionInfo): Int? {
    val displayedW = info.displayedWidthPx?.takeIf { it > 0 } ?: return null
    val baseW = when {
        info.hasDistinctRegion -> info.regionWidthPx
        else -> info.originalWidthPx
    }?.takeIf { it > 0 } ?: return null
    return ((displayedW.toFloat() / baseW.toFloat()) * 100f).roundToInt()
}

/** Formats physical pixel dimensions consistently, e.g. `1725 × 2475 px`. */
fun formatPixelDimensions(widthPx: Int, heightPx: Int): String = "$widthPx × $heightPx px"
