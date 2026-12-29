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
    EWA_ROBIDOUX,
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
    EWA_ROBIDOUX,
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
 * When a dedicated high-quality downsampling filter (`AREA`, `EWA_ROBIDOUX`, or `LANCZOS3`) is
 * selected, the LOD policy switches to strict `0.0f` tolerance so scans slightly below 2× screen
 * width (such as `1920 px` on a `1080 px` display) decode at full `sampleSize = 1` instead of
 * dropping to `960 px` and getting upscaled back. [ReaderDownsamplingMode.DEFAULT] preserves the
 * existing `0.15f` default tolerance unchanged.
 */
fun resolveLodResolutionTolerance(downsamplingMode: ReaderDownsamplingMode): Float = when (downsamplingMode) {
    ReaderDownsamplingMode.DEFAULT -> ReaderLodPolicy.DEFAULT_RESOLUTION_TOLERANCE_FRACTION
    ReaderDownsamplingMode.AREA,
    ReaderDownsamplingMode.EWA_ROBIDOUX,
    ReaderDownsamplingMode.LANCZOS3,
    -> 0.0f
}

/**
 * Maximum **encoded** source pixel count allowed to keep `sampleSize = 1` (bypassing power-of-two
 * `inSampleSize = 2` pre-decimation) when a custom downsampling filter is active on constrained
 * (or unknown-RAM) devices.
 *
 * `9 MP` (~36 MB ARGB_8888, covering scans up to ~2400×3400–2500×3500) prevents Android's
 * `inSampleSize = 2` from pre-decimating scans before the downsampler runs, while remaining
 * strictly bounded by the encoded texture limits and total resident working-set memory budget.
 */
const val CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS: Long = 9_000_000L

/** Default 64 MiB single-bitmap/working-set floor matching [TilePolicy.DEFAULT_WORKING_SET_COST_BUDGET_BYTES]. */
const val DEFAULT_READER_WORKING_SET_BUDGET_BYTES: Long = 64L * 1024L * 1024L

/**
 * High-RAM (8 GB+ class) custom-downsampling ceiling: 24 MP, 96 MB as ARGB_8888.
 *
 * More RAM must not raise it: a canvas throws on a bitmap above 100 MB up to Android 14 (150 MB later), and the
 * CPU resampler does not take a source above 24 MP either, so a larger page would crash or gain nothing.
 */
const val HIGH_RAM_CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS: Long = 24_000_000L

/** High-RAM (12 GB+ class) working-set memory budget (512 MiB) for custom downsampling. */
const val HIGH_RAM_READER_WORKING_SET_BUDGET_BYTES: Long = 512L * 1024L * 1024L

private const val GIB_BYTES: Long = 1024L * 1024L * 1024L
private const val RAM_TIER_6GB_MIN_BYTES: Long = (5.5 * GIB_BYTES).toLong()
private const val RAM_TIER_8GB_MIN_BYTES: Long = (7.2 * GIB_BYTES).toLong()
private const val RAM_TIER_12GB_MIN_BYTES: Long = 10L * GIB_BYTES

/**
 * Resolved decode working-set budget and full-resolution decode pixel cap for the active
 * downsampling mode and device physical RAM.
 */
data class ReaderDecodeBudget(
    val workingSetBudgetBytes: Long,
    val maxFullDecodePixels: Long,
)

/**
 * Resolves the decode memory budget and full-resolution decode pixel cap for [downsamplingMode]
 * scaled by [deviceTotalRamBytes] (`ActivityManager.MemoryInfo.totalMem` on Android).
 *
 * - [ReaderDownsamplingMode.DEFAULT] preserves the existing 64 MiB / `0L` behavior unchanged.
 * - Custom downsampling modes (`AREA`, `EWA_ROBIDOUX`, `LANCZOS3`) keep the 64 MiB / 9 MP floor
 *   on low-RAM or unknown-RAM devices. More RAM raises the working set up to 512 MiB, so that more pages stay
 *   decoded, but a single page only up to 24 MP (still bounded by the GPU's reported `maxTextureSize`).
 */
fun resolveReaderDecodeBudget(
    downsamplingMode: ReaderDownsamplingMode,
    deviceTotalRamBytes: Long = 0L,
): ReaderDecodeBudget = when (downsamplingMode) {
    ReaderDownsamplingMode.DEFAULT -> ReaderDecodeBudget(
        workingSetBudgetBytes = DEFAULT_READER_WORKING_SET_BUDGET_BYTES,
        maxFullDecodePixels = 0L,
    )
    ReaderDownsamplingMode.AREA,
    ReaderDownsamplingMode.EWA_ROBIDOUX,
    ReaderDownsamplingMode.LANCZOS3,
    -> when {
        deviceTotalRamBytes >= RAM_TIER_12GB_MIN_BYTES -> ReaderDecodeBudget(
            workingSetBudgetBytes = HIGH_RAM_READER_WORKING_SET_BUDGET_BYTES,
            maxFullDecodePixels = HIGH_RAM_CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS,
        )
        deviceTotalRamBytes >= RAM_TIER_8GB_MIN_BYTES -> ReaderDecodeBudget(
            workingSetBudgetBytes = 256L * 1024L * 1024L,
            maxFullDecodePixels = HIGH_RAM_CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS,
        )
        deviceTotalRamBytes >= RAM_TIER_6GB_MIN_BYTES -> ReaderDecodeBudget(
            workingSetBudgetBytes = 128L * 1024L * 1024L,
            maxFullDecodePixels = 16_000_000L,
        )
        else -> ReaderDecodeBudget(
            workingSetBudgetBytes = DEFAULT_READER_WORKING_SET_BUDGET_BYTES,
            maxFullDecodePixels = CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS,
        )
    }
}

/**
 * Returns the bounded full-resolution decode pixel ceiling for [downsamplingMode], or `0L` when
 * [ReaderDownsamplingMode.DEFAULT] is active so existing LOD behavior remains unchanged.
 */
fun resolveMaxFullDecodePixels(
    downsamplingMode: ReaderDownsamplingMode,
    deviceTotalRamBytes: Long = 0L,
): Long = resolveReaderDecodeBudget(downsamplingMode, deviceTotalRamBytes).maxFullDecodePixels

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
            ReaderDownsamplingMode.EWA_ROBIDOUX -> ReaderResampleFilter.EWA_ROBIDOUX
            ReaderDownsamplingMode.LANCZOS3 -> ReaderResampleFilter.LANCZOS3
        }
    }
}
