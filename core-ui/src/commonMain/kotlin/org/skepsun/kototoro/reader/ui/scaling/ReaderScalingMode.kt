package org.skepsun.kototoro.reader.ui.scaling

import org.skepsun.kototoro.reader.image.ReaderLodPolicy
import kotlin.math.abs

/**
 * Model-free enlargement filter used when a page's displayed pixel dimensions exceed its source
 * pixel dimensions (`displayed > source`).
 *
 * [DEFAULT] preserves Kototoro's existing rendering path (`FilterQuality.Medium`).
 */
enum class ReaderUpsamplingMode {
    DEFAULT,
    BILINEAR,
    BICUBIC_ANTI_RINGING,
    NEAREST,
}

/**
 * Model-free reduction filter used when a page's displayed pixel dimensions are smaller than its
 * source pixel dimensions (`displayed < source`).
 *
 * [DEFAULT] preserves Kototoro's existing rendering path (`FilterQuality.Medium`).
 */
enum class ReaderDownsamplingMode {
    DEFAULT,
    AREA,
    LANCZOS3,
}

/** Whether a draw operation enlarges, reduces, or maps 1:1 to source pixels. */
enum class ReaderScalingDirection {
    IDENTITY_1_TO_1,
    UPSAMPLING,
    DOWNSAMPLING,
}

/** Unified concrete resampling kernel for pure-Kotlin CPU evaluation and off-thread caching. */
enum class ReaderResampleFilter {
    NEAREST,
    BILINEAR,
    BICUBIC,
    BICUBIC_ANTI_RINGING,
    AREA,
    LANCZOS3,
}

/**
 * Classifies whether drawing a source bitmap of size `[srcWidth] × [srcHeight]` into
 * `[dstWidth] × [dstHeight]` physical pixels is an identity 1:1 copy, enlargement, or reduction.
 */
fun resolveReaderScalingDirection(
    srcWidth: Float,
    srcHeight: Float,
    dstWidth: Float,
    dstHeight: Float,
): ReaderScalingDirection {
    if (srcWidth <= 0f || srcHeight <= 0f || dstWidth <= 0f || dstHeight <= 0f) {
        return ReaderScalingDirection.IDENTITY_1_TO_1
    }
    if (abs(dstWidth - srcWidth) <= 0.5f && abs(dstHeight - srcHeight) <= 0.5f) {
        return ReaderScalingDirection.IDENTITY_1_TO_1
    }
    // Compare geometric ratio; enlarging on either dominant axis triggers upsampling.
    val ratioX = dstWidth / srcWidth
    val ratioY = dstHeight / srcHeight
    return if (ratioX > 1.001f || ratioY > 1.001f) {
        ReaderScalingDirection.UPSAMPLING
    } else {
        ReaderScalingDirection.DOWNSAMPLING
    }
}

/**
 * Returns the `ReaderLodPolicy.resolutionToleranceFraction` to use for the active
 * [downsamplingMode].
 *
 * When a dedicated high-quality downsampling filter (`AREA` or `LANCZOS3`) is selected, the LOD
 * policy switches to strict `0.0f` tolerance so scans slightly below 2× screen width (such as
 * `1920 px` on a `1080 px` display) decode at full `sampleSize = 1` instead of dropping to
 * `960 px` and getting upscaled back. [ReaderDownsamplingMode.DEFAULT] preserves the existing
 * `0.15f` default tolerance unchanged.
 */
fun resolveLodResolutionTolerance(downsamplingMode: ReaderDownsamplingMode): Float = when (downsamplingMode) {
    ReaderDownsamplingMode.DEFAULT -> ReaderLodPolicy.DEFAULT_RESOLUTION_TOLERANCE_FRACTION
    ReaderDownsamplingMode.AREA,
    ReaderDownsamplingMode.LANCZOS3,
    -> 0.0f
}

/**
 * Resolves the concrete [ReaderResampleFilter] for a `(src, dst)` resize under the user's
 * [upsamplingMode] and [downsamplingMode], or `null` when Kototoro's default draw path should run.
 */
fun resolveEffectiveResampleFilter(
    srcWidth: Float,
    srcHeight: Float,
    dstWidth: Float,
    dstHeight: Float,
    upsamplingMode: ReaderUpsamplingMode,
    downsamplingMode: ReaderDownsamplingMode,
): ReaderResampleFilter? {
    return when (resolveReaderScalingDirection(srcWidth, srcHeight, dstWidth, dstHeight)) {
        ReaderScalingDirection.IDENTITY_1_TO_1 -> {
            if (upsamplingMode == ReaderUpsamplingMode.DEFAULT && downsamplingMode == ReaderDownsamplingMode.DEFAULT) {
                null
            } else {
                ReaderResampleFilter.NEAREST
            }
        }
        ReaderScalingDirection.UPSAMPLING -> when (upsamplingMode) {
            ReaderUpsamplingMode.DEFAULT -> null
            ReaderUpsamplingMode.BILINEAR -> ReaderResampleFilter.BILINEAR
            ReaderUpsamplingMode.BICUBIC_ANTI_RINGING -> ReaderResampleFilter.BICUBIC_ANTI_RINGING
            ReaderUpsamplingMode.NEAREST -> ReaderResampleFilter.NEAREST
        }
        ReaderScalingDirection.DOWNSAMPLING -> when (downsamplingMode) {
            ReaderDownsamplingMode.DEFAULT -> null
            ReaderDownsamplingMode.AREA -> ReaderResampleFilter.AREA
            ReaderDownsamplingMode.LANCZOS3 -> ReaderResampleFilter.LANCZOS3
        }
    }
}
