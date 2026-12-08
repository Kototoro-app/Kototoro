package org.skepsun.kototoro.reader.ui.scaling

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
        if (filter == ReaderResampleFilter.EWA_ROBIDOUX) {
            return resamplePlaneEwaRobidoux(src, srcW, srcH, dstW, dstH)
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
     * Scratch-memory sizing plan for CPU radial [ReaderResampleFilter.EWA_ROBIDOUX].
     *
     * Caps total per-job scratch allocations across all parallel workers (row pixel buffers,
     * row tags, array header overhead, and per-output-column metadata/accumulators) to
     * [MAX_EWA_TOTAL_SCRATCH_BYTES] (4 MiB). When an extreme vertical shrink (e.g.
     * `2000x5000 -> 1x2` or `1024x1024 -> 1x1`) would exceed that cap, switches to a
     * single-row direct streaming pass (`ringRows = 1`) with bounded O(srcW + dstW) scratch.
     */
    data class EwaScratchPlan(
        val ringRows: Int,
        val scratchBytesPerWorker: Long,
        val useDirectStreamingFallback: Boolean,
    )

    fun resolveEwaScratchPlan(
        srcW: Int,
        srcH: Int,
        dstH: Int,
        workerCount: Int = 1,
        maxTotalScratchBytes: Long = MAX_EWA_TOTAL_SCRATCH_BYTES,
        dstW: Int = 1,
        srcSpanH: Double = srcH.toDouble(),
    ): EwaScratchPlan {
        val safeSrcW = srcW.coerceAtLeast(1)
        val safeSrcH = srcH.coerceAtLeast(1)
        val safeDstW = dstW.coerceAtLeast(1)
        val safeDstH = dstH.coerceAtLeast(1)
        val safeWorkers = workerCount.coerceAtLeast(1)
        val rowPayloadBytes = safeSrcW.toLong() * 4L
        val columnMetaBytes = safeDstW.toLong() * 12L // xCenters + xFirsts + xLasts
        val filterScaleY = max(1.0, srcSpanH.coerceAtLeast(1.0) / safeDstH.toDouble())
        val neededWindowRows = (ceil(4.0 * filterScaleY).toInt() + 2).coerceIn(1, safeSrcH)
        // Account for row payload, ringTag entry, and JVM IntArray object header + ref (~36 B/row).
        val ringBytesPerWorker = columnMetaBytes + neededWindowRows.toLong() * (rowPayloadBytes + 40L)
        val streamingBytesPerWorker = rowPayloadBytes + safeDstW.toLong() * 32L // rowBuf + meta + 5 float accumulators
        val perWorkerBudget = maxTotalScratchBytes / safeWorkers
        return if (ringBytesPerWorker <= perWorkerBudget) {
            EwaScratchPlan(
                ringRows = neededWindowRows,
                scratchBytesPerWorker = ringBytesPerWorker,
                useDirectStreamingFallback = false,
            )
        } else {
            EwaScratchPlan(
                ringRows = 1,
                scratchBytesPerWorker = streamingBytesPerWorker,
                useDirectStreamingFallback = true,
            )
        }
    }

    /**
     * Precomputed immutable resampling plan for [resampleArgb8888FromRows], allowing platform callers
     * (e.g., Android coroutines) to dispatch output-row chunks with structured concurrency and
     * cooperative per-row cancellation without adding coroutine dependencies to `core-ui`.
     *
     * Optional [padLeft], [padTop], [padRight], and [padBottom] expose decoded seam-padding pixels
     * around the logical `[srcW] × [srcH]` tile rect, while [srcOriginX]/[srcOriginY]/[srcSpanW]/
     * [srcSpanH] carry the exact continuous page-to-screen mapping across fractional tile boundaries.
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
        val padLeft: Int = 0,
        val padTop: Int = 0,
        val padRight: Int = 0,
        val padBottom: Int = 0,
        val srcOriginX: Double = padLeft.toDouble(),
        val srcOriginY: Double = padTop.toDouble(),
        val srcSpanW: Double = srcW.toDouble(),
        val srcSpanH: Double = srcH.toDouble(),
        private val isIdentityCopy: Boolean = false,
    ) {
        val paddedSrcW: Int = srcW + padLeft + padRight
        val paddedSrcH: Int = srcH + padTop + padBottom

        fun executeRowRange(
            yStart: Int,
            yEnd: Int,
            dst: IntArray,
            readSourceRow: (sy: Int, rowOut: IntArray) -> Unit,
            checkCancelled: (() -> Unit)? = null,
            workerCount: Int = 1,
        ) {
            if (yStart >= yEnd) return
            if (isIdentityCopy) {
                val rowBuf = IntArray(paddedSrcW)
                for (y in yStart until yEnd) {
                    checkCancelled?.invoke()
                    readSourceRow(y + padTop, rowBuf)
                    rowBuf.copyInto(
                        dst,
                        destinationOffset = y * dstW,
                        startIndex = padLeft,
                        endIndex = padLeft + dstW,
                    )
                }
                return
            }

            if (filter == ReaderResampleFilter.NEAREST && nearestMapX != null) {
                val rowBuf = IntArray(paddedSrcW)
                var cachedSy = -1
                val scaleY = srcSpanH / dstH.toDouble()
                for (y in yStart until yEnd) {
                    checkCancelled?.invoke()
                    val sy = floor(srcOriginY + (y + 0.5) * scaleY).toInt().coerceIn(0, paddedSrcH - 1)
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

            if (filter == ReaderResampleFilter.EWA_ROBIDOUX) {
                executeEwaRobidouxRowRange(yStart, yEnd, dst, readSourceRow, checkCancelled, workerCount)
                return
            }

            val h = hTable ?: return
            val v = vTable ?: return
            val applyAntiRinging = filter == ReaderResampleFilter.BICUBIC_ANTI_RINGING
            val useLinearLight = isLinearLightFilter(filter)
            val ringCap = (v.maxTaps + 2).coerceAtLeast(4).coerceAtMost(paddedSrcH)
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
            // Downsampling filters accumulate in linear light (sRGB -> Linear -> Filter -> sRGB) to
            // preserve physical luminance and eliminate gamma-intermodulation screentone banding.
            val ringR = FloatArray(ringCap * dstW)
            val ringG = FloatArray(ringCap * dstW)
            val ringB = FloatArray(ringCap * dstW)
            val ringA = FloatArray(ringCap * dstW)
            val ringTag = IntArray(ringCap) { -1 }
            val srcRowBuf = IntArray(paddedSrcW)
            val arRow0 = if (applyAntiRinging) IntArray(paddedSrcW) else null
            val arRow1 = if (applyAntiRinging) IntArray(paddedSrcW) else null
            var cachedArY0 = -1
            var cachedArY1 = -1

            fun ensureHorizRow(bufY: Int): Int {
                val slot = bufY % ringCap
                if (ringTag[slot] == bufY) return slot
                readSourceRow(bufY, srcRowBuf)
                val base = slot * dstW
                if (useLinearLight) {
                    val srgbToLin = SRGB_TO_LINEAR_LUT
                    for (x in 0 until dstW) {
                        val start = hStarts[x]
                        val count = hCounts[x]
                        val wBase = x * hMaxTaps
                        var r = 0f
                        var g = 0f
                        var b = 0f
                        var a = 0f
                        for (k in 0 until count) {
                            val bx = (start + k).coerceIn(0, paddedSrcW - 1)
                            val px = srcRowBuf[bx]
                            val w = hWeights[wBase + k]
                            val aByte = (px ushr 24) and 0xFF
                            if (aByte == 255) {
                                a += w
                                r += srgbToLin[(px ushr 16) and 0xFF] * w
                                g += srgbToLin[(px ushr 8) and 0xFF] * w
                                b += srgbToLin[px and 0xFF] * w
                            } else if (aByte > 0) {
                                val aw = (aByte * INV_255) * w
                                a += aw
                                r += srgbToLin[(px ushr 16) and 0xFF] * aw
                                g += srgbToLin[(px ushr 8) and 0xFF] * aw
                                b += srgbToLin[px and 0xFF] * aw
                            }
                        }
                        val idx = base + x
                        ringA[idx] = a
                        ringR[idx] = r
                        ringG[idx] = g
                        ringB[idx] = b
                    }
                } else {
                    for (x in 0 until dstW) {
                        val start = hStarts[x]
                        val count = hCounts[x]
                        val wBase = x * hMaxTaps
                        var r = 0f
                        var g = 0f
                        var b = 0f
                        var a = 0f
                        for (k in 0 until count) {
                            val bx = (start + k).coerceIn(0, paddedSrcW - 1)
                            val px = srcRowBuf[bx]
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
                }
                ringTag[slot] = bufY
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
                    val by = (start + k).coerceIn(0, paddedSrcH - 1)
                    slotIndices[k] = ensureHorizRow(by) * dstW
                }
                if (applyAntiRinging && y0Table != null && arRow0 != null && arRow1 != null) {
                    val sy0 = y0Table[y].coerceIn(0, paddedSrcH - 1)
                    val sy1 = (y0Table[y] + 1).coerceIn(0, paddedSrcH - 1)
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
                        val sx0 = x0Table[x].coerceIn(0, paddedSrcW - 1)
                        val sx1 = (x0Table[x] + 1).coerceIn(0, paddedSrcW - 1)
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
                    // Recover straight color from the positive, UNCLAMPED filtered alpha before
                    // clamping output opacity so negative-lobe alpha overshoot (e.g. Lanczos3
                    // producing a = 1.04 on constant #808080 ink) never shifts ink brightness.
                    if (a <= ALPHA_EPSILON) {
                        dst[dstRow + x] = 0
                    } else if (useLinearLight) {
                        val aOut = a.coerceIn(0f, 1f)
                        val ai = (aOut * 255f).roundToInt().coerceIn(0, 255)
                        val ri: Int
                        val gi: Int
                        val bi: Int
                        if (abs(a - 1f) <= EXACT_OPAQUE_TOLERANCE) {
                            ri = linearToSrgbByte(r)
                            gi = linearToSrgbByte(g)
                            bi = linearToSrgbByte(b)
                        } else {
                            val invA = 1f / a
                            ri = linearToSrgbByte(r * invA)
                            gi = linearToSrgbByte(g * invA)
                            bi = linearToSrgbByte(b * invA)
                        }
                        dst[dstRow + x] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
                    } else {
                        val aOut = a.coerceIn(0f, 1f)
                        val ai = (aOut * 255f).roundToInt().coerceIn(0, 255)
                        val invA = 1f / a
                        val ri = (r * invA).roundToInt().coerceIn(0, 255)
                        val gi = (g * invA).roundToInt().coerceIn(0, 255)
                        val bi = (b * invA).roundToInt().coerceIn(0, 255)
                        dst[dstRow + x] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
                    }
                }
            }
        }

        private fun executeEwaRobidouxRowRange(
            yStart: Int,
            yEnd: Int,
            dst: IntArray,
            readSourceRow: (sy: Int, rowOut: IntArray) -> Unit,
            checkCancelled: (() -> Unit)?,
            workerCount: Int,
        ) {
            val scaleX = srcSpanW / dstW.toDouble()
            val scaleY = srcSpanH / dstH.toDouble()
            val filterScaleX = max(1.0, scaleX)
            val filterScaleY = max(1.0, scaleY)
            val invScaleX = (1.0 / filterScaleX).toFloat()
            val invScaleY = (1.0 / filterScaleY).toFloat()
            val supportX = 2.0 * filterScaleX
            val supportY = 2.0 * filterScaleY
            val srgbToLin = SRGB_TO_LINEAR_LUT

            val scratchPlan = resolveEwaScratchPlan(
                srcW = paddedSrcW,
                srcH = paddedSrcH,
                dstH = dstH,
                workerCount = workerCount,
                dstW = dstW,
                srcSpanH = srcSpanH,
            )

            // Precompute horizontal centers and bounds in padded buffer coordinates.
            val xCenters = FloatArray(dstW) { x -> (srcOriginX + (x + 0.5) * scaleX - 0.5).toFloat() }
            val xFirsts = IntArray(dstW) { x -> floor(xCenters[x] - supportX).toInt() + 1 }
            val xLasts = IntArray(dstW) { x -> floor(xCenters[x] + supportX).toInt() }
            val maxXSpan = (ceil(2.0 * supportX).toInt() + 1).coerceAtLeast(1)
            val pollInsideSx = checkCancelled != null && maxXSpan >= 2048

            if (scratchPlan.useDirectStreamingFallback) {
                // Bounded single-row streaming fallback: O(paddedSrcW + dstW) scratch memory even
                // under extreme vertical shrink (e.g. 2000x5000 -> 1x2 or 1024x1024 -> 1x1), with
                // cooperative per-row and long-span cancellation checks.
                val rowBuf = IntArray(paddedSrcW)
                val accW = FloatArray(dstW)
                val accA = FloatArray(dstW)
                val accR = FloatArray(dstW)
                val accG = FloatArray(dstW)
                val accB = FloatArray(dstW)
                var cachedBufY = -1

                for (y in yStart until yEnd) {
                    checkCancelled?.invoke()
                    val centerY = (srcOriginY + (y + 0.5) * scaleY - 0.5).toFloat()
                    val yFirst = floor(centerY - supportY).toInt() + 1
                    val yLast = floor(centerY + supportY).toInt()
                    accW.fill(0f)
                    accA.fill(0f)
                    accR.fill(0f)
                    accG.fill(0f)
                    accB.fill(0f)

                    for (sy in yFirst..yLast) {
                        checkCancelled?.invoke()
                        val dy = (sy - centerY) * invScaleY
                        val dy2 = dy * dy
                        if (dy2 >= 4.0f) continue
                        val by = sy.coerceIn(0, paddedSrcH - 1)
                        if (by != cachedBufY) {
                            readSourceRow(by, rowBuf)
                            cachedBufY = by
                            checkCancelled?.invoke()
                        }
                        for (x in 0 until dstW) {
                            if ((x and 63) == 63) checkCancelled?.invoke()
                            val centerX = xCenters[x]
                            val xFirst = xFirsts[x]
                            val xLast = xLasts[x]
                            var sW = 0f
                            var sA = 0f
                            var sR = 0f
                            var sG = 0f
                            var sB = 0f
                            for (sx in xFirst..xLast) {
                                if (pollInsideSx && ((sx - xFirst) and 2047) == 2047) checkCancelled!!.invoke()
                                val dx = (sx - centerX) * invScaleX
                                val r2 = dx * dx + dy2
                                if (r2 >= 4.0f) continue
                                val w = robidouxWeight(sqrt(r2))
                                sW += w
                                val px = rowBuf[sx.coerceIn(0, paddedSrcW - 1)]
                                val aByte = (px ushr 24) and 0xFF
                                if (aByte == 255) {
                                    sA += w
                                    sR += srgbToLin[(px ushr 16) and 0xFF] * w
                                    sG += srgbToLin[(px ushr 8) and 0xFF] * w
                                    sB += srgbToLin[px and 0xFF] * w
                                } else if (aByte > 0) {
                                    val aw = (aByte * INV_255) * w
                                    sA += aw
                                    sR += srgbToLin[(px ushr 16) and 0xFF] * aw
                                    sG += srgbToLin[(px ushr 8) and 0xFF] * aw
                                    sB += srgbToLin[px and 0xFF] * aw
                                }
                            }
                            accW[x] += sW
                            accA[x] += sA
                            accR[x] += sR
                            accG[x] += sG
                            accB[x] += sB
                        }
                    }

                    val dstRow = y * dstW
                    val fallbackBy = centerY.roundToInt().coerceIn(0, paddedSrcH - 1)
                    for (x in 0 until dstW) {
                        val sumW = accW[x]
                        if (abs(sumW) <= 1e-6f) {
                            if (fallbackBy != cachedBufY) {
                                readSourceRow(fallbackBy, rowBuf)
                                cachedBufY = fallbackBy
                            }
                            dst[dstRow + x] = rowBuf[xCenters[x].roundToInt().coerceIn(0, paddedSrcW - 1)]
                        } else {
                            dst[dstRow + x] = packLinearPremulPixel(
                                sumW = sumW,
                                sumA = accA[x],
                                sumR = accR[x],
                                sumG = accG[x],
                                sumB = accB[x],
                            )
                        }
                    }
                }
                return
            }

            val ringCap = scratchPlan.ringRows
            val ringRows = Array(ringCap) { IntArray(paddedSrcW) }
            val ringTag = IntArray(ringCap) { -1 }

            fun ensureSourceRow(by: Int): IntArray {
                val clamped = by.coerceIn(0, paddedSrcH - 1)
                val slot = clamped % ringCap
                if (ringTag[slot] != clamped) {
                    checkCancelled?.invoke()
                    readSourceRow(clamped, ringRows[slot])
                    ringTag[slot] = clamped
                }
                return ringRows[slot]
            }

            val pollSyStride = if (checkCancelled != null) {
                when {
                    maxXSpan >= 256 -> 1
                    maxXSpan >= 32 -> 16
                    else -> 0
                }
            } else {
                0
            }

            for (y in yStart until yEnd) {
                checkCancelled?.invoke()
                val centerY = (srcOriginY + (y + 0.5) * scaleY - 0.5).toFloat()
                val yFirst = floor(centerY - supportY).toInt() + 1
                val yLast = floor(centerY + supportY).toInt()
                val clampedFirst = yFirst.coerceIn(0, paddedSrcH - 1)
                val clampedLast = yLast.coerceIn(0, paddedSrcH - 1)
                // Distinct rows in [clampedFirst..clampedLast] <= ringCap, so every slot stays live
                // for the full output row without allocating per-row pointer or dy2 arrays.
                for (by in clampedFirst..clampedLast) {
                    ensureSourceRow(by)
                }
                checkCancelled?.invoke()

                val dstRow = y * dstW
                val checkInsideRow = checkCancelled != null && ((yLast - yFirst + 1) * maxXSpan >= 128)

                for (x in 0 until dstW) {
                    if (checkInsideRow && (x and 63) == 63) checkCancelled.invoke()
                    val centerX = xCenters[x]
                    val xFirst = xFirsts[x]
                    val xLast = xLasts[x]
                    var sumW = 0f
                    var sumA = 0f
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f

                    for (sy in yFirst..yLast) {
                        if (pollSyStride != 0 && ((sy - yFirst) and (pollSyStride - 1)) == 0) {
                            checkCancelled!!.invoke()
                        }
                        val dy = (sy - centerY) * invScaleY
                        val dy2 = dy * dy
                        if (dy2 >= 4.0f) continue
                        val row = ringRows[sy.coerceIn(0, paddedSrcH - 1) % ringCap]
                        for (sx in xFirst..xLast) {
                            if (pollInsideSx && ((sx - xFirst) and 2047) == 2047) checkCancelled!!.invoke()
                            val dx = (sx - centerX) * invScaleX
                            val r2 = dx * dx + dy2
                            if (r2 >= 4.0f) continue
                            val w = robidouxWeight(sqrt(r2))
                            sumW += w
                            val px = row[sx.coerceIn(0, paddedSrcW - 1)]
                            val aByte = (px ushr 24) and 0xFF
                            if (aByte == 255) {
                                sumA += w
                                sumR += srgbToLin[(px ushr 16) and 0xFF] * w
                                sumG += srgbToLin[(px ushr 8) and 0xFF] * w
                                sumB += srgbToLin[px and 0xFF] * w
                            } else if (aByte > 0) {
                                val aw = (aByte * INV_255) * w
                                sumA += aw
                                sumR += srgbToLin[(px ushr 16) and 0xFF] * aw
                                sumG += srgbToLin[(px ushr 8) and 0xFF] * aw
                                sumB += srgbToLin[px and 0xFF] * aw
                            }
                        }
                    }

                    if (abs(sumW) <= 1e-6f) {
                        val fallbackRow = ensureSourceRow(centerY.roundToInt())
                        dst[dstRow + x] = fallbackRow[centerX.roundToInt().coerceIn(0, paddedSrcW - 1)]
                    } else {
                        dst[dstRow + x] = packLinearPremulPixel(sumW, sumA, sumR, sumG, sumB)
                    }
                }
            }
        }

        private fun packLinearPremulPixel(
            sumW: Float,
            sumA: Float,
            sumR: Float,
            sumG: Float,
            sumB: Float,
        ): Int {
            val invW = 1f / sumW
            val aRaw = sumA * invW
            if (aRaw <= ALPHA_EPSILON) return 0
            val aOut = aRaw.coerceIn(0f, 1f)
            val ai = (aOut * 255f).roundToInt().coerceIn(0, 255)
            val rLin: Float
            val gLin: Float
            val bLin: Float
            if (abs(aRaw - 1f) <= EXACT_OPAQUE_TOLERANCE) {
                rLin = sumR * invW
                gLin = sumG * invW
                bLin = sumB * invW
            } else {
                val invWA = invW / aRaw
                rLin = sumR * invWA
                gLin = sumG * invWA
                bLin = sumB * invWA
            }
            val ri = linearToSrgbByte(rLin)
            val gi = linearToSrgbByte(gLin)
            val bi = linearToSrgbByte(bLin)
            return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
    }

    fun prepareArgbResample(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        filter: ReaderResampleFilter,
        padLeft: Int = 0,
        padTop: Int = 0,
        padRight: Int = 0,
        padBottom: Int = 0,
        srcOffsetX: Float = 0f,
        srcOffsetY: Float = 0f,
        srcSpanW: Float = srcW.toFloat(),
        srcSpanH: Float = srcH.toFloat(),
    ): ArgbResamplePlan {
        require(srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
            "Dimensions must be positive: ${srcW}x$srcH -> ${dstW}x$dstH"
        }
        val pL = padLeft.coerceAtLeast(0)
        val pT = padTop.coerceAtLeast(0)
        val pR = padRight.coerceAtLeast(0)
        val pB = padBottom.coerceAtLeast(0)
        val paddedW = srcW + pL + pR
        val paddedH = srcH + pT + pB
        val originX = pL.toDouble() + srcOffsetX.toDouble()
        val originY = pT.toDouble() + srcOffsetY.toDouble()
        val spanW = srcSpanW.toDouble().coerceAtLeast(1e-4)
        val spanH = srcSpanH.toDouble().coerceAtLeast(1e-4)
        val isIdentityCopy = srcW == dstW &&
            srcH == dstH &&
            abs(srcOffsetX) <= 1e-4f &&
            abs(srcOffsetY) <= 1e-4f &&
            abs(srcSpanW - dstW) <= 1e-4f &&
            abs(srcSpanH - dstH) <= 1e-4f
        if (isIdentityCopy) {
            return ArgbResamplePlan(
                srcW, srcH, dstW, dstH, filter, null, null, null, null, null,
                pL, pT, pR, pB, originX, originY, spanW, spanH, isIdentityCopy = true,
            )
        }
        if (filter == ReaderResampleFilter.NEAREST) {
            val scaleX = spanW / dstW.toDouble()
            val mapX = IntArray(dstW) { x -> floor(originX + (x + 0.5) * scaleX).toInt().coerceIn(0, paddedW - 1) }
            return ArgbResamplePlan(
                srcW, srcH, dstW, dstH, filter, null, null, null, null, mapX,
                pL, pT, pR, pB, originX, originY, spanW, spanH,
            )
        }
        if (filter == ReaderResampleFilter.EWA_ROBIDOUX) {
            return ArgbResamplePlan(
                srcW, srcH, dstW, dstH, filter, null, null, null, null, null,
                pL, pT, pR, pB, originX, originY, spanW, spanH,
            )
        }
        val hTable = buildTapTable(paddedW, dstW, filter, srcOrigin = originX, srcSpan = spanW)
        val vTable = buildTapTable(paddedH, dstH, filter, srcOrigin = originY, srcSpan = spanH)
        val applyAntiRinging = filter == ReaderResampleFilter.BICUBIC_ANTI_RINGING
        val x0Table = if (applyAntiRinging) {
            val scaleX = spanW / dstW.toDouble()
            IntArray(dstW) { x -> floor(originX + (x + 0.5) * scaleX - 0.5).toInt() }
        } else {
            null
        }
        val y0Table = if (applyAntiRinging) {
            val scaleY = spanH / dstH.toDouble()
            IntArray(dstH) { y -> floor(originY + (y + 0.5) * scaleY - 0.5).toInt() }
        } else {
            null
        }
        return ArgbResamplePlan(
            srcW, srcH, dstW, dstH, filter, hTable, vTable, x0Table, y0Table, null,
            pL, pT, pR, pB, originX, originY, spanW, spanH,
        )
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

    private fun resamplePlaneEwaRobidoux(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
    ): FloatArray {
        val dst = FloatArray(dstW * dstH)
        val scaleX = srcW.toDouble() / dstW.toDouble()
        val scaleY = srcH.toDouble() / dstH.toDouble()
        val filterScaleX = max(1.0, scaleX)
        val filterScaleY = max(1.0, scaleY)
        val invScaleX = (1.0 / filterScaleX).toFloat()
        val invScaleY = (1.0 / filterScaleY).toFloat()
        val supportX = 2.0 * filterScaleX
        val supportY = 2.0 * filterScaleY

        for (y in 0 until dstH) {
            val centerY = ((y + 0.5) * scaleY - 0.5).toFloat()
            val yFirst = floor(centerY - supportY).toInt() + 1
            val yLast = floor(centerY + supportY).toInt()
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val centerX = ((x + 0.5) * scaleX - 0.5).toFloat()
                val xFirst = floor(centerX - supportX).toInt() + 1
                val xLast = floor(centerX + supportX).toInt()
                var sumW = 0f
                var sum = 0f
                for (sy in yFirst..yLast) {
                    val dy = (sy - centerY) * invScaleY
                    val dy2 = dy * dy
                    if (dy2 >= 4.0f) continue
                    val rowOffset = sy.coerceIn(0, srcH - 1) * srcW
                    for (sx in xFirst..xLast) {
                        val dx = (sx - centerX) * invScaleX
                        val r2 = dx * dx + dy2
                        if (r2 >= 4.0f) continue
                        val w = robidouxWeight(sqrt(r2))
                        sumW += w
                        sum += src[rowOffset + sx.coerceIn(0, srcW - 1)] * w
                    }
                }
                dst[dstRow + x] = if (abs(sumW) > 1e-6f) {
                    sum / sumW
                } else {
                    src[centerY.roundToInt().coerceIn(0, srcH - 1) * srcW + centerX.roundToInt().coerceIn(0, srcW - 1)]
                }
            }
        }
        return dst
    }

    private fun buildTapTable(
        srcSize: Int,
        dstSize: Int,
        filter: ReaderResampleFilter,
        srcOrigin: Double = 0.0,
        srcSpan: Double = srcSize.toDouble(),
    ): TapTable {
        val scale = srcSpan / dstSize.toDouble()
        val filterScale = if (scale > 1.0) scale else 1.0
        val baseRadius = when (filter) {
            ReaderResampleFilter.NEAREST -> 0.5
            ReaderResampleFilter.BILINEAR -> 1.0
            ReaderResampleFilter.BICUBIC,
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            ReaderResampleFilter.EWA_ROBIDOUX,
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
                val leftEdge = srcOrigin + i.toDouble() * scale
                val rightEdge = srcOrigin + (i + 1).toDouble() * scale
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
                val center = srcOrigin + (i + 0.5) * scale - 0.5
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
                        ReaderResampleFilter.EWA_ROBIDOUX -> robidouxWeight(dist.toFloat()).toDouble()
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

    /**
     * Nicolas Robidoux Keys cubic (`B = 12 / (19 + 9*sqrt(2))`, `C = 113 / (58 + 216*sqrt(2))`),
     * evaluated radially as an Elliptical Weighted Average (EWA) filter for isotropic 45°
     * screentone anti-aliasing with near-zero ringing.
     */
    internal fun robidouxWeight(r: Float): Float = when {
        r < 1.0f -> ((ROBIDOUX_P3 * r + ROBIDOUX_P2) * r * r) + ROBIDOUX_P0
        r < 2.0f -> (((ROBIDOUX_Q3 * r + ROBIDOUX_Q2) * r + ROBIDOUX_Q1) * r) + ROBIDOUX_Q0
        else -> 0.0f
    }

    private fun isLinearLightFilter(filter: ReaderResampleFilter): Boolean = when (filter) {
        ReaderResampleFilter.AREA,
        ReaderResampleFilter.EWA_ROBIDOUX,
        ReaderResampleFilter.LANCZOS3,
        -> true
        else -> false
    }

    internal fun srgbByteToLinear(channel: Int): Float = SRGB_TO_LINEAR_LUT[channel.coerceIn(0, 255)]

    internal fun linearToSrgbByte(linear: Float): Int {
        val x = linear.coerceIn(0f, 1f)
        if (x <= 0.0031308f) {
            return (x * 12.92f * 255f).roundToInt().coerceIn(0, 255)
        }
        val idx = (x * (LINEAR_LUT_SIZE - 1) + 0.5f).toInt().coerceIn(0, LINEAR_LUT_SIZE - 1)
        return LINEAR_TO_SRGB_LUT[idx].toInt() and 0xFF
    }

    private const val INV_255 = 1f / 255f
    private const val ALPHA_EPSILON = 1e-5f
    private const val EXACT_OPAQUE_TOLERANCE = 1e-4f
    private const val LINEAR_LUT_SIZE = 4096
    const val MAX_EWA_TOTAL_SCRATCH_BYTES: Long = 4L * 1024L * 1024L

    // Exact Robidoux cubic parameters: B = 12 / (19 + 9*sqrt(2)), C = 113 / (58 + 216*sqrt(2))
    private const val ROBIDOUX_B = 0.378215755f
    private const val ROBIDOUX_C = 0.310892122f
    private const val ROBIDOUX_P3 = (12f - 9f * ROBIDOUX_B - 6f * ROBIDOUX_C) / 6f
    private const val ROBIDOUX_P2 = (-18f + 12f * ROBIDOUX_B + 6f * ROBIDOUX_C) / 6f
    private const val ROBIDOUX_P0 = (6f - 2f * ROBIDOUX_B) / 6f
    private const val ROBIDOUX_Q3 = (-ROBIDOUX_B - 6f * ROBIDOUX_C) / 6f
    private const val ROBIDOUX_Q2 = (6f * ROBIDOUX_B + 30f * ROBIDOUX_C) / 6f
    private const val ROBIDOUX_Q1 = (-12f * ROBIDOUX_B - 48f * ROBIDOUX_C) / 6f
    private const val ROBIDOUX_Q0 = (8f * ROBIDOUX_B + 24f * ROBIDOUX_C) / 6f

    private val SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
        val s = i / 255.0
        if (s <= 0.04045) {
            (s / 12.92).toFloat()
        } else {
            ((s + 0.055) / 1.055).pow(2.4).toFloat()
        }
    }

    private val LINEAR_TO_SRGB_LUT: ByteArray = ByteArray(LINEAR_LUT_SIZE) { i ->
        val l = i.toDouble() / (LINEAR_LUT_SIZE - 1).toDouble()
        val s = if (l <= 0.0031308) {
            l * 12.92
        } else {
            1.055 * l.pow(1.0 / 2.4) - 0.055
        }
        (s * 255.0).roundToInt().coerceIn(0, 255).toByte()
    }

    private fun min4f(a: Float, b: Float, c: Float, d: Float): Float = min(min(a, b), min(c, d))
    private fun max4f(a: Float, b: Float, c: Float, d: Float): Float = max(max(a, b), max(c, d))
}
