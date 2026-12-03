package org.skepsun.kototoro.reader.ui.scaling

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin, shared separable image resampler implementing the exact model-free scaling kernels
 * evaluated for the manga reader:
 * - **Bicubic (anti-ringing):** Catmull-Rom 4×4 cubic clamped to the local 2×2 source neighborhood
 *   `[min, max]` per channel (eliminates halo overshoot while retaining the sharper cubic edge).
 * - **Scale-aware Lanczos3:** 3-lobe Lanczos whose support widens proportionally to `src / dst`
 *   during reduction to suppress high-frequency screentone aliasing while retaining valid detail.
 * - **Fractional area average:** Exact piecewise-constant pixel-footprint box integration.
 * - **Bilinear & Nearest:** Reference baselines and 1:1 identity pass-through.
 *
 * Uses half-pixel center-aligned coordinates `((dst + 0.5) * src / dst) - 0.5` so `1:1` preserves
 * the source pixel grid unchanged.
 */
object ReaderScalingResampler {

    internal class TapTable(
        val dstSize: Int,
        val maxTaps: Int,
        val starts: IntArray,
        val counts: IntArray,
        val weights: FloatArray,
    )

    /**
     * Resamples a single-channel floating-point plane (`[0..255]` or arbitrary float scale).
     * Used directly by unit tests to verify halo, 10–90% edge width, gradient monotonicity, and
     * Nyquist contrast transfer against reference probes.
     */
    fun resamplePlane(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        filter: ReaderResampleFilter,
    ): FloatArray {
        require(srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
            "Dimensions must be positive: ${srcW}x$srcH -> ${dstW}x$dstH"
        }
        require(src.size >= srcW * srcH) { "Source plane too small: ${src.size} < ${srcW * srcH}" }
        if (srcW == dstW && srcH == dstH) {
            return src.copyOf(srcW * srcH)
        }
        if (filter == ReaderResampleFilter.NEAREST) {
            return resamplePlaneNearest(src, srcW, srcH, dstW, dstH)
        }

        val hTable = buildTapTable(srcW, dstW, filter)
        val vTable = buildTapTable(srcH, dstH, filter)

        // Pass 1: Horizontal (srcW x srcH -> dstW x srcH)
        val tmp = FloatArray(dstW * srcH)
        for (y in 0 until srcH) {
            val srcRow = y * srcW
            val tmpRow = y * dstW
            for (x in 0 until dstW) {
                val start = hTable.starts[x]
                val count = hTable.counts[x]
                val wBase = x * hTable.maxTaps
                var sum = 0f
                for (k in 0 until count) {
                    val sx = (start + k).coerceIn(0, srcW - 1)
                    sum += src[srcRow + sx] * hTable.weights[wBase + k]
                }
                tmp[tmpRow + x] = sum
            }
        }

        // Pass 2: Vertical (dstW x srcH -> dstW x dstH)
        val dst = FloatArray(dstW * dstH)
        for (y in 0 until dstH) {
            val start = vTable.starts[y]
            val count = vTable.counts[y]
            val wBase = y * vTable.maxTaps
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                var sum = 0f
                for (k in 0 until count) {
                    val sy = (start + k).coerceIn(0, srcH - 1)
                    sum += tmp[sy * dstW + x] * vTable.weights[wBase + k]
                }
                dst[dstRow + x] = sum
            }
        }

        if (filter == ReaderResampleFilter.BICUBIC_ANTI_RINGING) {
            applyPlaneAntiRingingClamp(src, srcW, srcH, dst, dstW, dstH)
        }
        return dst
    }

    /**
     * Precomputed immutable resampling plan for [resampleArgb8888FromRows], allowing platform callers
     * (e.g., Android coroutines) to dispatch output-row chunks with structured concurrency and
     * cooperative per-row cancellation without adding coroutine dependencies to `core-ui`.
     */
    class ArgbResamplePlan internal constructor(
        val srcW: Int,
        val srcH: Int,
        val dstW: Int,
        val dstH: Int,
        val filter: ReaderResampleFilter,
        private val hTable: TapTable?,
        private val vTable: TapTable?,
        private val x0Table: IntArray?,
        private val y0Table: IntArray?,
        private val nearestMapX: IntArray?,
    ) {
        fun executeRowRange(
            yStart: Int,
            yEnd: Int,
            dst: IntArray,
            readSourceRow: (sy: Int, rowOut: IntArray) -> Unit,
            checkCancelled: (() -> Unit)? = null,
        ) {
            if (yStart >= yEnd) return
            if (srcW == dstW && srcH == dstH) {
                val rowBuf = IntArray(srcW)
                for (y in yStart until yEnd) {
                    checkCancelled?.invoke()
                    readSourceRow(y, rowBuf)
                    rowBuf.copyInto(dst, destinationOffset = y * dstW, startIndex = 0, endIndex = dstW)
                }
                return
            }

            if (filter == ReaderResampleFilter.NEAREST && nearestMapX != null) {
                val rowBuf = IntArray(srcW)
                var cachedSy = -1
                for (y in yStart until yEnd) {
                    checkCancelled?.invoke()
                    val sy = floor((y + 0.5) * srcH / dstH).toInt().coerceIn(0, srcH - 1)
                    if (sy != cachedSy) {
                        readSourceRow(sy, rowBuf)
                        cachedSy = sy
                    }
                    val dstRow = y * dstW
                    for (x in 0 until dstW) {
                        dst[dstRow + x] = rowBuf[nearestMapX[x]]
                    }
                }
                return
            }

            val h = hTable ?: return
            val v = vTable ?: return
            val applyAntiRinging = filter == ReaderResampleFilter.BICUBIC_ANTI_RINGING
            val ringCap = (v.maxTaps + 2).coerceAtLeast(4)
            val hStarts = h.starts
            val hCounts = h.counts
            val hWeights = h.weights
            val hMaxTaps = h.maxTaps
            val vStarts = v.starts
            val vCounts = v.counts
            val vWeights = v.weights
            val vMaxTaps = v.maxTaps

            // Per-worker L2-cache-friendly rolling window of horizontally-filtered premultiplied
            // float rows (~200 KB total instead of ~43 MB full-page intermediate).
            // Filtering in premultiplied RGB*alpha avoids dark fringes on transparent PNG/WebP edges.
            val ringR = FloatArray(ringCap * dstW)
            val ringG = FloatArray(ringCap * dstW)
            val ringB = FloatArray(ringCap * dstW)
            val ringA = FloatArray(ringCap * dstW)
            val ringTag = IntArray(ringCap) { -1 }
            val srcRowBuf = IntArray(srcW)
            val arRow0 = if (applyAntiRinging) IntArray(srcW) else null
            val arRow1 = if (applyAntiRinging) IntArray(srcW) else null
            var cachedArY0 = -1
            var cachedArY1 = -1

            fun ensureHorizRow(sy: Int): Int {
                val slot = sy % ringCap
                if (ringTag[slot] == sy) return slot
                readSourceRow(sy, srcRowBuf)
                val base = slot * dstW
                for (x in 0 until dstW) {
                    val start = hStarts[x]
                    val count = hCounts[x]
                    val wBase = x * hMaxTaps
                    var r = 0f
                    var g = 0f
                    var b = 0f
                    var a = 0f
                    for (k in 0 until count) {
                        val sx = (start + k).coerceIn(0, srcW - 1)
                        val px = srcRowBuf[sx]
                        val w = hWeights[wBase + k]
                        val aNorm = ((px ushr 24) and 0xFF) * INV_255
                        val aw = aNorm * w
                        a += aw
                        r += ((px ushr 16) and 0xFF) * aw
                        g += ((px ushr 8) and 0xFF) * aw
                        b += (px and 0xFF) * aw
                    }
                    val idx = base + x
                    ringA[idx] = a
                    ringR[idx] = r
                    ringG[idx] = g
                    ringB[idx] = b
                }
                ringTag[slot] = sy
                return slot
            }

            val slotIndices = IntArray(vMaxTaps)
            for (y in yStart until yEnd) {
                checkCancelled?.invoke()
                val start = vStarts[y]
                val count = vCounts[y]
                val wBase = y * vMaxTaps
                val dstRow = y * dstW
                for (k in 0 until count) {
                    val sy = (start + k).coerceIn(0, srcH - 1)
                    slotIndices[k] = ensureHorizRow(sy) * dstW
                }
                if (applyAntiRinging && y0Table != null && arRow0 != null && arRow1 != null) {
                    val sy0 = y0Table[y].coerceIn(0, srcH - 1)
                    val sy1 = (y0Table[y] + 1).coerceIn(0, srcH - 1)
                    if (sy0 != cachedArY0) {
                        readSourceRow(sy0, arRow0)
                        cachedArY0 = sy0
                    }
                    if (sy1 != cachedArY1) {
                        readSourceRow(sy1, arRow1)
                        cachedArY1 = sy1
                    }
                }

                for (x in 0 until dstW) {
                    var r = 0f
                    var g = 0f
                    var b = 0f
                    var a = 0f
                    for (k in 0 until count) {
                        val idx = slotIndices[k] + x
                        val w = vWeights[wBase + k]
                        a += ringA[idx] * w
                        r += ringR[idx] * w
                        g += ringG[idx] * w
                        b += ringB[idx] * w
                    }
                    if (applyAntiRinging && x0Table != null && arRow0 != null && arRow1 != null) {
                        val sx0 = x0Table[x].coerceIn(0, srcW - 1)
                        val sx1 = (x0Table[x] + 1).coerceIn(0, srcW - 1)
                        val p00 = arRow0[sx0]
                        val p10 = arRow0[sx1]
                        val p01 = arRow1[sx0]
                        val p11 = arRow1[sx1]

                        val a00 = ((p00 ushr 24) and 0xFF) * INV_255
                        val a10 = ((p10 ushr 24) and 0xFF) * INV_255
                        val a01 = ((p01 ushr 24) and 0xFF) * INV_255
                        val a11 = ((p11 ushr 24) and 0xFF) * INV_255

                        val r00 = ((p00 ushr 16) and 0xFF) * a00
                        val r10 = ((p10 ushr 16) and 0xFF) * a10
                        val r01 = ((p01 ushr 16) and 0xFF) * a01
                        val r11 = ((p11 ushr 16) and 0xFF) * a11

                        val g00 = ((p00 ushr 8) and 0xFF) * a00
                        val g10 = ((p10 ushr 8) and 0xFF) * a10
                        val g01 = ((p01 ushr 8) and 0xFF) * a01
                        val g11 = ((p11 ushr 8) and 0xFF) * a11

                        val b00 = (p00 and 0xFF) * a00
                        val b10 = (p10 and 0xFF) * a10
                        val b01 = (p01 and 0xFF) * a01
                        val b11 = (p11 and 0xFF) * a11

                        a = a.coerceIn(min4f(a00, a10, a01, a11), max4f(a00, a10, a01, a11))
                        r = r.coerceIn(min4f(r00, r10, r01, r11), max4f(r00, r10, r01, r11))
                        g = g.coerceIn(min4f(g00, g10, g01, g11), max4f(g00, g10, g01, g11))
                        b = b.coerceIn(min4f(b00, b10, b01, b11), max4f(b00, b10, b01, b11))
                    }
                    val aClamped = a.coerceIn(0f, 1f)
                    if (aClamped <= ALPHA_EPSILON) {
                        dst[dstRow + x] = 0
                    } else {
                        val maxPremul = 255f * aClamped
                        val invA = 1f / aClamped
                        val ai = (aClamped * 255f).roundToInt().coerceIn(0, 255)
                        val ri = (r.coerceIn(0f, maxPremul) * invA).roundToInt().coerceIn(0, 255)
                        val gi = (g.coerceIn(0f, maxPremul) * invA).roundToInt().coerceIn(0, 255)
                        val bi = (b.coerceIn(0f, maxPremul) * invA).roundToInt().coerceIn(0, 255)
                        dst[dstRow + x] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
                    }
                }
            }
        }
    }

    fun prepareArgbResample(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        filter: ReaderResampleFilter,
    ): ArgbResamplePlan {
        require(srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
            "Dimensions must be positive: ${srcW}x$srcH -> ${dstW}x$dstH"
        }
        if (srcW == dstW && srcH == dstH) {
            return ArgbResamplePlan(srcW, srcH, dstW, dstH, filter, null, null, null, null, null)
        }
        if (filter == ReaderResampleFilter.NEAREST) {
            val mapX = IntArray(dstW) { x -> floor((x + 0.5) * srcW / dstW).toInt().coerceIn(0, srcW - 1) }
            return ArgbResamplePlan(srcW, srcH, dstW, dstH, filter, null, null, null, null, mapX)
        }
        val hTable = buildTapTable(srcW, dstW, filter)
        val vTable = buildTapTable(srcH, dstH, filter)
        val applyAntiRinging = filter == ReaderResampleFilter.BICUBIC_ANTI_RINGING
        val x0Table = if (applyAntiRinging) {
            IntArray(dstW) { x -> floor((x + 0.5) * srcW / dstW - 0.5).toInt() }
        } else {
            null
        }
        val y0Table = if (applyAntiRinging) {
            IntArray(dstH) { y -> floor((y + 0.5) * srcH / dstH - 0.5).toInt() }
        } else {
            null
        }
        return ArgbResamplePlan(srcW, srcH, dstW, dstH, filter, hTable, vTable, x0Table, y0Table, null)
    }

    /**
     * Resamples an `ARGB_8888` packed pixel buffer (`0xAARRGGBB`, straight alpha) from
     * `[srcW] × [srcH]` to `[dstW] × [dstH]` in premultiplied alpha space using a streaming
     * per-worker ring buffer so peak temporary memory stays O(dstW × maxTaps) (~200 KB).
     */
    fun resampleArgb8888(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        filter: ReaderResampleFilter,
        forEachRowRange: ((Int, (Int, Int) -> Unit) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null,
    ): IntArray {
        require(srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
            "Dimensions must be positive: ${srcW}x$srcH -> ${dstW}x$dstH"
        }
        require(src.size >= srcW * srcH) { "Source ARGB array too small: ${src.size} < ${srcW * srcH}" }
        if (srcW == dstW && srcH == dstH) {
            return src.copyOf(srcW * srcH)
        }
        return resampleArgb8888FromRows(
            srcW = srcW,
            srcH = srcH,
            dstW = dstW,
            dstH = dstH,
            filter = filter,
            readSourceRow = { sy, rowOut ->
                src.copyInto(rowOut, destinationOffset = 0, startIndex = sy * srcW, endIndex = (sy + 1) * srcW)
            },
            forEachRowRange = forEachRowRange,
            checkCancelled = checkCancelled,
        )
    }

    /**
     * Streaming row-reader variant of [resampleArgb8888] that reads one source scanline at a time
     * via [readSourceRow], avoiding a full-image `IntArray(srcW * srcH)` allocation on large pages.
     */
    fun resampleArgb8888FromRows(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        filter: ReaderResampleFilter,
        readSourceRow: (sy: Int, rowOut: IntArray) -> Unit,
        forEachRowRange: ((Int, (Int, Int) -> Unit) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null,
    ): IntArray {
        val plan = prepareArgbResample(srcW, srcH, dstW, dstH, filter)
        val runRows: (Int, (Int, Int) -> Unit) -> Unit = forEachRowRange ?: { total, fn -> fn(0, total) }
        val dst = IntArray(dstW * dstH)
        runRows(dstH) { yStart, yEnd ->
            plan.executeRowRange(yStart, yEnd, dst, readSourceRow, checkCancelled)
        }
        return dst
    }

    private fun applyPlaneAntiRingingClamp(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dst: FloatArray,
        dstW: Int,
        dstH: Int,
    ) {
        val x0 = IntArray(dstW) { x -> floor((x + 0.5) * srcW / dstW - 0.5).toInt() }
        for (y in 0 until dstH) {
            val y0 = floor((y + 0.5) * srcH / dstH - 0.5).toInt()
            val sy0 = y0.coerceIn(0, srcH - 1)
            val sy1 = (y0 + 1).coerceIn(0, srcH - 1)
            val row0 = sy0 * srcW
            val row1 = sy1 * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx0 = x0[x].coerceIn(0, srcW - 1)
                val sx1 = (x0[x] + 1).coerceIn(0, srcW - 1)
                val v00 = src[row0 + sx0]
                val v10 = src[row0 + sx1]
                val v01 = src[row1 + sx0]
                val v11 = src[row1 + sx1]
                val lo = min(min(v00, v10), min(v01, v11))
                val hi = max(max(v00, v10), max(v01, v11))
                dst[dstRow + x] = dst[dstRow + x].coerceIn(lo, hi)
            }
        }
    }

    private fun resamplePlaneNearest(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): FloatArray {
        val dst = FloatArray(dstW * dstH)
        val mapX = IntArray(dstW) { x -> floor((x + 0.5) * srcW / dstW).toInt().coerceIn(0, srcW - 1) }
        for (y in 0 until dstH) {
            val sy = floor((y + 0.5) * srcH / dstH).toInt().coerceIn(0, srcH - 1)
            val srcRow = sy * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                dst[dstRow + x] = src[srcRow + mapX[x]]
            }
        }
        return dst
    }

    private fun buildTapTable(srcSize: Int, dstSize: Int, filter: ReaderResampleFilter): TapTable {
        val scale = srcSize.toDouble() / dstSize.toDouble()
        val filterScale = if (scale > 1.0) scale else 1.0
        val baseRadius = when (filter) {
            ReaderResampleFilter.NEAREST -> 0.5
            ReaderResampleFilter.BILINEAR -> 1.0
            ReaderResampleFilter.BICUBIC,
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            -> 2.0
            ReaderResampleFilter.AREA -> 0.5
            ReaderResampleFilter.LANCZOS3 -> 3.0
        }
        val support = baseRadius * filterScale
        val maxTaps = (ceil(support * 2.0).toInt() + 2).coerceAtLeast(2)
        val starts = IntArray(dstSize)
        val counts = IntArray(dstSize)
        val weights = FloatArray(dstSize * maxTaps)

        for (i in 0 until dstSize) {
            val wBase = i * maxTaps
            if (filter == ReaderResampleFilter.AREA) {
                // Exact fractional pixel-area coverage over [leftEdge, rightEdge] in source pixel coords.
                val leftEdge = i.toDouble() * scale
                val rightEdge = (i + 1).toDouble() * scale
                val first = floor(leftEdge).toInt()
                val last = (ceil(rightEdge).toInt() - 1).coerceAtLeast(first)
                val count = (last - first + 1).coerceAtMost(maxTaps)
                starts[i] = first
                counts[i] = count
                var sum = 0.0
                for (k in 0 until count) {
                    val sx = first + k
                    val overlap = (min(rightEdge, sx + 1.0) - max(leftEdge, sx.toDouble())).coerceAtLeast(0.0)
                    weights[wBase + k] = overlap.toFloat()
                    sum += overlap
                }
                if (sum > 0.0) {
                    val inv = (1.0 / sum).toFloat()
                    for (k in 0 until count) weights[wBase + k] *= inv
                } else {
                    counts[i] = 1
                    starts[i] = floor((leftEdge + rightEdge) * 0.5).toInt().coerceIn(0, srcSize - 1)
                    weights[wBase] = 1f
                }
            } else {
                val center = (i + 0.5) * scale - 0.5
                val first = floor(center - support).toInt() + 1
                val last = floor(center + support).toInt()
                val count = (last - first + 1).coerceIn(1, maxTaps)
                starts[i] = first
                counts[i] = count
                var sum = 0.0
                for (k in 0 until count) {
                    val sx = first + k
                    val dist = abs(sx - center) / filterScale
                    val w = when (filter) {
                        ReaderResampleFilter.BILINEAR -> max(0.0, 1.0 - dist)
                        ReaderResampleFilter.BICUBIC,
                        ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                        -> catmullRom(dist)
                        ReaderResampleFilter.LANCZOS3 -> lanczos3(dist)
                        ReaderResampleFilter.NEAREST,
                        ReaderResampleFilter.AREA,
                        -> 1.0
                    }
                    weights[wBase + k] = w.toFloat()
                    sum += w
                }
                if (abs(sum) > 1e-9) {
                    val inv = (1.0 / sum).toFloat()
                    for (k in 0 until count) weights[wBase + k] *= inv
                } else {
                    counts[i] = 1
                    starts[i] = center.roundToInt().coerceIn(0, srcSize - 1)
                    weights[wBase] = 1f
                }
            }
        }
        return TapTable(dstSize, maxTaps, starts, counts, weights)
    }

    /** Catmull-Rom cubic kernel (`B = 0, C = 0.5`). */
    private fun catmullRom(x: Double): Double = when {
        x < 1.0 -> (1.5 * x - 2.5) * x * x + 1.0
        x < 2.0 -> ((-0.5 * x + 2.5) * x - 4.0) * x + 2.0
        else -> 0.0
    }

    /** Lanczos 3-lobe windowed sinc kernel (`a = 3`). */
    private fun lanczos3(x: Double): Double = when {
        x < 1e-8 -> 1.0
        x < 3.0 -> {
            val pix = PI * x
            (sin(pix) / pix) * (sin(pix / 3.0) / (pix / 3.0))
        }
        else -> 0.0
    }

    private const val INV_255 = 1f / 255f
    private const val ALPHA_EPSILON = 1e-5f

    private fun min4f(a: Float, b: Float, c: Float, d: Float): Float = min(min(a, b), min(c, d))
    private fun max4f(a: Float, b: Float, c: Float, d: Float): Float = max(max(a, b), max(c, d))
}
