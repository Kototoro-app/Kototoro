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
    /** Visual position of this page when two pages are visible together; rendered through localized strings. */
    val pageSlot: ReaderPageSlot? = null,
    /** Companion page in a double-page spread, if any. */
    val secondaryPage: ReaderPageResolutionInfo? = null,
    /** Diagnostic decoded bitmap/tile width & renderer name (optional). */
    val decodedWidthPx: Int? = null,
    val decodedHeightPx: Int? = null,
    val rendererName: String? = null,
    /**
     * Full (un-cropped, un-split) size of the image the region was measured in. When it differs from the
     * authoritative original (for example a super-resolution output), the region is rescaled back into
     * original pixel space by [withRegionInOriginalSpace].
     */
    val regionSourceWidthPx: Int? = null,
    val regionSourceHeightPx: Int? = null,
    /** True when the renderer is drawing an enhanced (super-resolution) image rather than the original. */
    val isEnhancedSource: Boolean = false,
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

/** Visual (left-to-right) position of a page inside a two-page spread. */
enum class ReaderPageSlot { LEFT, RIGHT }

/**
 * Assigns [ReaderPageSlot]s to the placements of one spread from their on-screen left edges, so a
 * right-to-left spread whose first placement is drawn on the right is still labelled by where it appears.
 * Returns nulls when fewer than two placements are visible.
 */
fun resolveSpreadPageSlots(placementLefts: List<Float>): List<ReaderPageSlot?> {
    if (placementLefts.size < 2) return placementLefts.map { null }
    val leftmost = placementLefts.indices.minBy { placementLefts[it] }
    return placementLefts.indices.map { index ->
        if (index == leftmost) ReaderPageSlot.LEFT else ReaderPageSlot.RIGHT
    }
}

/**
 * Projects the reported crop/split region into authoritative original pixel space.
 *
 * Renderers measure the region inside the image they actually decode, which may be a super-resolution
 * output larger than the original. Dividing that region by the original width would inflate the scale,
 * so the region is rescaled by `original / regionSource` when both are known; when the source space
 * cannot be established for an enhanced image the region is dropped and the original size is used.
 */
fun ReaderPageResolutionInfo.withRegionInOriginalSpace(): ReaderPageResolutionInfo {
    val regionW = regionWidthPx?.takeIf { it > 0 } ?: return this
    val regionH = regionHeightPx?.takeIf { it > 0 } ?: return this
    if (!isCropped && !isSplit) return this
    val sourceW = regionSourceWidthPx?.takeIf { it > 0 }
    val sourceH = regionSourceHeightPx?.takeIf { it > 0 }
    val origW = originalWidthPx?.takeIf { it > 0 }
    val origH = originalHeightPx?.takeIf { it > 0 }
    return when {
        sourceW != null && sourceH != null && origW != null && origH != null -> {
            if (sourceW == origW && sourceH == origH) {
                this
            } else {
                copy(
                    regionWidthPx = (regionW.toLong() * origW / sourceW).toInt().coerceIn(1, origW),
                    regionHeightPx = (regionH.toLong() * origH / sourceH).toInt().coerceIn(1, origH),
                )
            }
        }
        isEnhancedSource -> copy(regionWidthPx = null, regionHeightPx = null)
        else -> this
    }
}

/** Drops diagnostic-only fields, leaving what the page information card renders. */
fun ReaderPageResolutionInfo.withoutDiagnostics(): ReaderPageResolutionInfo =
    if (decodedWidthPx == null && decodedHeightPx == null && rendererName == null) {
        this
    } else {
        copy(decodedWidthPx = null, decodedHeightPx = null, rendererName = null)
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
