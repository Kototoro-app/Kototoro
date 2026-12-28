package org.skepsun.kototoro.reader.ui.scaling

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class ReaderScalingResamplerTest {

    @Test
    fun lodResolutionToleranceMatchesPolicy() {
        assertEquals(0.15f, resolveLodResolutionTolerance(ReaderDownsamplingMode.DEFAULT), 1e-6f)
        assertEquals(0.0f, resolveLodResolutionTolerance(ReaderDownsamplingMode.AREA), 1e-6f)
        assertEquals(0.0f, resolveLodResolutionTolerance(ReaderDownsamplingMode.EWA_ROBIDOUX), 1e-6f)
        assertEquals(0.0f, resolveLodResolutionTolerance(ReaderDownsamplingMode.LANCZOS3), 1e-6f)

        assertEquals(0L, resolveMaxFullDecodePixels(ReaderDownsamplingMode.DEFAULT))
        assertEquals(CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS, resolveMaxFullDecodePixels(ReaderDownsamplingMode.AREA))
        assertEquals(CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS, resolveMaxFullDecodePixels(ReaderDownsamplingMode.EWA_ROBIDOUX))
        assertEquals(CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS, resolveMaxFullDecodePixels(ReaderDownsamplingMode.LANCZOS3))

        val gib = 1024L * 1024L * 1024L
        // DEFAULT stays conservative even on 12GB+ devices
        val defaultOn12Gb = resolveReaderDecodeBudget(ReaderDownsamplingMode.DEFAULT, 12L * gib)
        assertEquals(DEFAULT_READER_WORKING_SET_BUDGET_BYTES, defaultOn12Gb.workingSetBudgetBytes)
        assertEquals(0L, defaultOn12Gb.maxFullDecodePixels)

        // 4GB stays at the 64 MiB / 9 MP floor
        val lanczosOn4Gb = resolveReaderDecodeBudget(ReaderDownsamplingMode.LANCZOS3, 4L * gib)
        assertEquals(DEFAULT_READER_WORKING_SET_BUDGET_BYTES, lanczosOn4Gb.workingSetBudgetBytes)
        assertEquals(CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS, lanczosOn4Gb.maxFullDecodePixels)

        // 8GB scales to 256 MiB / 32 MP (covers 5732x4075 = 23.4 MP / 93 MB)
        val lanczosOn8Gb = resolveReaderDecodeBudget(ReaderDownsamplingMode.LANCZOS3, 8L * gib)
        assertEquals(256L * 1024L * 1024L, lanczosOn8Gb.workingSetBudgetBytes)
        assertEquals(32_000_000L, lanczosOn8Gb.maxFullDecodePixels)

        // 12GB+ (~11 GiB reported totalMem) unlocks the max 512 MiB / 64 MP (8192x8192) tier
        val lanczosOn12Gb = resolveReaderDecodeBudget(ReaderDownsamplingMode.LANCZOS3, 11L * gib)
        assertEquals(HIGH_RAM_READER_WORKING_SET_BUDGET_BYTES, lanczosOn12Gb.workingSetBudgetBytes)
        assertEquals(HIGH_RAM_CUSTOM_DOWNSAMPLING_MAX_FULL_DECODE_PIXELS, lanczosOn12Gb.maxFullDecodePixels)
    }

    @Test
    fun scalingDirectionClassifiesIdentityEnlargementAndReduction() {
        assertEquals(
            ReaderScalingDirection.IDENTITY_1_TO_1,
            resolveReaderScalingDirection(1080f, 1550f, 1080f, 1550f),
        )
        assertEquals(
            ReaderScalingDirection.UPSAMPLING,
            resolveReaderScalingDirection(600f, 900f, 1080f, 1620f),
        )
        assertEquals(
            ReaderScalingDirection.DOWNSAMPLING,
            resolveReaderScalingDirection(1725f, 2475f, 1080f, 1550f),
        )
        assertNull(
            resolveEffectiveResampleFilter(
                srcWidth = 600f,
                srcHeight = 900f,
                dstWidth = 1080f,
                dstHeight = 1620f,
                upsamplingMode = ReaderUpsamplingMode.DEFAULT,
                downsamplingMode = ReaderDownsamplingMode.DEFAULT,
            ),
        )
        assertEquals(
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            resolveEffectiveResampleFilter(
                srcWidth = 600f,
                srcHeight = 900f,
                dstWidth = 1080f,
                dstHeight = 1620f,
                upsamplingMode = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING,
                downsamplingMode = ReaderDownsamplingMode.LANCZOS3,
            ),
        )
        assertEquals(
            ReaderResampleFilter.LANCZOS3,
            resolveEffectiveResampleFilter(
                srcWidth = 1725f,
                srcHeight = 2475f,
                dstWidth = 1080f,
                dstHeight = 1550f,
                upsamplingMode = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING,
                downsamplingMode = ReaderDownsamplingMode.LANCZOS3,
            ),
        )
        assertEquals(
            ReaderResampleFilter.EWA_ROBIDOUX,
            resolveEffectiveResampleFilter(
                srcWidth = 1920f,
                srcHeight = 2700f,
                dstWidth = 1080f,
                dstHeight = 1519f,
                upsamplingMode = ReaderUpsamplingMode.DEFAULT,
                downsamplingMode = ReaderDownsamplingMode.EWA_ROBIDOUX,
            ),
        )
    }

    @Test
    fun enlargementAntiRingingEliminatesStepHaloWhileStayingSharperThanBilinear() {
        val srcW = 64
        val srcH = 16
        val dstW = 256
        val dstH = 64
        val step = FloatArray(srcW * srcH) { idx ->
            if ((idx % srcW) < 32) 32f else 224f
        }
        val ramp = FloatArray(srcW * srcH) { idx ->
            val x = idx % srcW
            32f + (224f - 32f) * (x.toFloat() / (srcW - 1))
        }

        val bilinearStep = ReaderScalingResampler.resamplePlane(step, srcW, srcH, dstW, dstH, ReaderResampleFilter.BILINEAR)
        val bicubicStep = ReaderScalingResampler.resamplePlane(step, srcW, srcH, dstW, dstH, ReaderResampleFilter.BICUBIC)
        val limitedStep = ReaderScalingResampler.resamplePlane(step, srcW, srcH, dstW, dstH, ReaderResampleFilter.BICUBIC_ANTI_RINGING)

        val bilinearRow = bilinearStep.sliceArray(32 * dstW until 33 * dstW)
        val bicubicRow = bicubicStep.sliceArray(32 * dstW until 33 * dstW)
        val limitedRow = limitedStep.sliceArray(32 * dstW until 33 * dstW)

        val bicubicHalo = max(32f - bicubicRow.min(), bicubicRow.max() - 224f)
        val limitedHalo = max(32f - limitedRow.min(), limitedRow.max() - 224f)
        val bilinearWidth = edgeWidth10to90(bilinearRow)
        val bicubicWidth = edgeWidth10to90(bicubicRow)
        val limitedWidth = edgeWidth10to90(limitedRow)

        assertTrue(bicubicHalo > 10f, "Unclamped bicubic should exhibit ringing halo (got $bicubicHalo)")
        assertTrue(limitedHalo <= 1e-4f, "Anti-ringing bicubic must eliminate halo (got $limitedHalo)")
        assertTrue(
            limitedWidth < bilinearWidth - 0.3f,
            "Anti-ringing bicubic edge ($limitedWidth px) should stay sharper than bilinear ($bilinearWidth px)",
        )
        assertTrue(
            kotlin.math.abs(limitedWidth - bicubicWidth) < 0.25f,
            "Anti-ringing edge width ($limitedWidth px) should track bicubic ($bicubicWidth px)",
        )

        val limitedRamp = ReaderScalingResampler.resamplePlane(
            ramp,
            srcW,
            srcH,
            dstW,
            dstH,
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
        )
        val rampRow = limitedRamp.sliceArray(32 * dstW + 8 until 33 * dstW - 8)
        var reversals = 0
        for (i in 0 until rampRow.size - 1) {
            if (rampRow[i + 1] - rampRow[i] < -0.001f) reversals++
        }
        assertEquals(0, reversals, "Anti-ringing bicubic must not introduce gradient reversals on a smooth ramp")
    }

    @Test
    fun downsamplingLanczos3SuppressesAboveNyquistAliasingAndRetainsValidDetail() {
        val sourceWidth = 1725
        val amplitude = 90.0
        val phases = doubleArrayOf(0.0, 0.25, 0.5, 0.75)

        for (targetWidth in intArrayOf(1080, 432)) {
            val aboveNyquistFreq = 0.43
            val validDetailFreq = 0.85 * targetWidth.toDouble() / sourceWidth.toDouble() / 2.0

            fun meanTransfer(filter: ReaderResampleFilter, freq: Double): Double {
                return phases.map { phase ->
                    val input = FloatArray(sourceWidth) { x ->
                        (128.0 + amplitude * sin(2.0 * PI * freq * (x + phase))).toFloat()
                    }
                    val output = ReaderScalingResampler.resamplePlane(
                        src = input,
                        srcW = sourceWidth,
                        srcH = 1,
                        dstW = targetWidth,
                        dstH = 1,
                        filter = filter,
                    )
                    contrastTransferPercent(output, amplitude)
                }.average()
            }

            val areaResidual = meanTransfer(ReaderResampleFilter.AREA, aboveNyquistFreq)
            val areaRetained = meanTransfer(ReaderResampleFilter.AREA, validDetailFreq)
            val lanczosResidual = meanTransfer(ReaderResampleFilter.LANCZOS3, aboveNyquistFreq)
            val lanczosRetained = meanTransfer(ReaderResampleFilter.LANCZOS3, validDetailFreq)

            assertTrue(
                lanczosResidual < 4.0,
                "Lanczos3 residual false contrast at $sourceWidth->$targetWidth should be <4% (got $lanczosResidual%)",
            )
            assertTrue(
                lanczosRetained > 70.0,
                "Lanczos3 retained valid detail at $sourceWidth->$targetWidth should be >70% (got $lanczosRetained%)",
            )
            assertTrue(
                lanczosResidual < areaResidual * 0.35,
                "Lanczos3 ($lanczosResidual%) should suppress aliasing far better than Area ($areaResidual%) at $targetWidth",
            )
            assertTrue(
                lanczosRetained > areaRetained + 3.0,
                "Lanczos3 ($lanczosRetained%) should retain more valid detail than Area ($areaRetained%) at $targetWidth",
            )
        }
    }

    @Test
    fun oneToOneIdentityIsBitExactAcrossAllFilters() {
        val w = 32
        val h = 24
        val src = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            (0xFF shl 24) or ((x * 7) shl 16) or ((y * 10) shl 8) or ((x + y) * 3)
        }
        for (filter in ReaderResampleFilter.entries) {
            val out = ReaderScalingResampler.resampleArgb8888(src, w, h, w, h, filter)
            assertTrue(src.contentEquals(out), "1:1 resize with $filter must be bit-exact")
        }
    }

    @Test
    fun argb8888ColorEdgesStayHaloFreeAndPreserveColorChannels() {
        val srcW = 32
        val srcH = 16
        val dstW = 128
        val dstH = 64
        // Distinct saturated colour step (deep indigo -> warm cream) to verify per-channel clamping.
        val leftColor = (0xFF shl 24) or (24 shl 16) or (48 shl 8) or 140
        val rightColor = (0xFF shl 24) or (240 shl 16) or (220 shl 8) or 180
        val src = IntArray(srcW * srcH) { idx ->
            if ((idx % srcW) < 16) leftColor else rightColor
        }
        val out = ReaderScalingResampler.resampleArgb8888(
            src = src,
            srcW = srcW,
            srcH = srcH,
            dstW = dstW,
            dstH = dstH,
            filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
        )
        for (p in out) {
            val a = (p ushr 24) and 0xFF
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            assertEquals(255, a)
            assertTrue(r in 24..240, "Red channel out of step bounds: $r")
            assertTrue(g in 48..220, "Green channel out of step bounds: $g")
            assertTrue(b in 140..180, "Blue channel out of step bounds: $b")
        }
    }

    @Test
    fun streamingRowResamplerMatchesSingleChunkAcrossParallelWorkerSeams() {
        val srcW = 197
        val srcH = 143
        val dstW = 113
        val dstH = 89
        val src = IntArray(srcW * srcH) { idx ->
            val x = idx % srcW
            val y = idx / srcW
            val r = ((x * 5 + y * 3) % 256)
            val g = ((x * 2 + y * 7) % 256)
            val b = ((x * 11 + y * 13) % 256)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val fourChunkDispatcher: (Int, (Int, Int) -> Unit) -> Unit = { total, block ->
            val chunk = (total + 3) / 4
            for (w in 0 until 4) {
                val start = w * chunk
                val end = minOf(total, start + chunk)
                if (start < end) block(start, end)
            }
        }
        for (filter in listOf(
            ReaderResampleFilter.LANCZOS3,
            ReaderResampleFilter.EWA_ROBIDOUX,
            ReaderResampleFilter.AREA,
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
        )) {
            val single = ReaderScalingResampler.resampleArgb8888(src, srcW, srcH, dstW, dstH, filter)
            val chunked = ReaderScalingResampler.resampleArgb8888(src, srcW, srcH, dstW, dstH, filter, fourChunkDispatcher)
            assertTrue(single.contentEquals(chunked), "Streaming ring resampler ($filter) must be bit-exact across worker seams")
        }
    }

    @Test
    fun transparentEdgesDoNotDarkenUnderAreaOrLanczos3() {
        // Two-pixel probe: opaque red (#FFFF0000) + transparent black (#00000000) reduced to 1x1.
        // Straight-alpha filtering produced #80800000 (darkened to 191 on white).
        // Premultiplied filtering must return ~#80FF0000 (255 red when composited over white).
        val src = intArrayOf(0xFFFF0000.toInt(), 0x00000000)
        for (filter in listOf(
            ReaderResampleFilter.AREA,
            ReaderResampleFilter.EWA_ROBIDOUX,
            ReaderResampleFilter.LANCZOS3,
            ReaderResampleFilter.BILINEAR,
        )) {
            val out = ReaderScalingResampler.resampleArgb8888(src, 2, 1, 1, 1, filter)
            val px = out[0]
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            assertTrue(a in 127..129, "$filter alpha should be ~128 (got $a)")
            assertEquals(255, r, "$filter red must remain 255 without darkening (got $r, argb=0x${px.toUInt().toString(16)})")
            assertEquals(0, g, "$filter green must remain 0")
            assertEquals(0, b, "$filter blue must remain 0")

            // Composition over white: red must stay 255, green/blue ~127.
            val alphaF = a / 255.0
            val overWhiteR = r * alphaF + 255.0 * (1.0 - alphaF)
            val overBlackR = r * alphaF
            assertTrue(overWhiteR > 254.0, "$filter red over white darkened to $overWhiteR")
            assertTrue(overBlackR in 126.0..129.0, "$filter red over black expected ~127.5 (got $overBlackR)")
        }

        // Fully transparent image must remain clean zero alpha / zero RGB.
        val clearSrc = IntArray(16) { 0x00000000 }
        for (filter in listOf(
            ReaderResampleFilter.AREA,
            ReaderResampleFilter.EWA_ROBIDOUX,
            ReaderResampleFilter.LANCZOS3,
            ReaderResampleFilter.BICUBIC_ANTI_RINGING,
        )) {
            val out = ReaderScalingResampler.resampleArgb8888(clearSrc, 4, 4, 2, 2, filter)
            assertTrue(out.all { it == 0 }, "$filter on fully transparent image must stay 0x00000000")
        }

        // Sharp opaque-to-transparent step under Lanczos3 (negative lobe overshoot must stay clamped).
        val stepSrc = IntArray(32 * 4) { idx ->
            if ((idx % 32) < 16) 0xFFFF4020.toInt() else 0x00000000
        }
        val stepOut = ReaderScalingResampler.resampleArgb8888(stepSrc, 32, 4, 16, 2, ReaderResampleFilter.LANCZOS3)
        for (px in stepOut) {
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            if (a > 8) {
                assertTrue(r >= 245, "Lanczos3 transparent boundary darkened red channel to $r (alpha=$a)")
            }
        }
    }

    @Test
    fun linearLightDownsamplingConservesEnergyOnCheckerboardAndTranslucentEdges() {
        // 50% black/white 1px checkerboard reduced 2:1 must average to 0.5 linear light (~sRGB 188),
        // NOT naive sRGB 128 (~0.214 linear light).
        val w = 32
        val h = 32
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val checker = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (((x + y) and 1) == 0) white else black
        }
        for (filter in listOf(
            ReaderResampleFilter.AREA,
            ReaderResampleFilter.EWA_ROBIDOUX,
            ReaderResampleFilter.LANCZOS3,
        )) {
            val out = ReaderScalingResampler.resampleArgb8888(checker, w, h, w / 2, h / 2, filter)
            // Sample interior away from border clamping
            val center = out[(h / 4) * (w / 2) + (w / 4)]
            val r = (center ushr 16) and 0xFF
            val g = (center ushr 8) and 0xFF
            val b = center and 0xFF
            assertTrue(
                r in 185..191 && g in 185..191 && b in 185..191,
                "$filter linear-light checkerboard center expected ~188, got ($r, $g, $b)",
            )
        }

        // Translucent mid-gray (alpha=128, rgb=176) + transparent (0x00000000) reduced 2:1
        // must preserve straight RGB ~176 and alpha ~64 in linear-light premultiplied space.
        val translucentSrc = intArrayOf(0x80B0B0B0.toInt(), 0x00000000)
        for (filter in listOf(
            ReaderResampleFilter.AREA,
            ReaderResampleFilter.EWA_ROBIDOUX,
            ReaderResampleFilter.LANCZOS3,
        )) {
            val out = ReaderScalingResampler.resampleArgb8888(translucentSrc, 2, 1, 1, 1, filter)
            val px = out[0]
            val a = (px ushr 24) and 0xFF
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            assertTrue(a in 63..65, "$filter translucent alpha expected ~64, got $a")
            assertTrue(
                r in 174..178 && g in 174..178 && b in 174..178,
                "$filter translucent linear-light RGB expected ~176, got ($r, $g, $b)",
            )
        }
    }

    @Test
    fun radialEwaRobidouxSuppresses45DegreeScreentoneCornerLeakageBetterThanSeparableLanczos3() {
        // Construct a 45-degree diagonal screentone whose 1D axis frequencies (fx = fy = 0.27 cyc/px)
        // lie INSIDE the square passband of separable Lanczos3 at 1.78x reduction (cutoff = 0.281 cyc/px),
        // but OUTSIDE the circular Nyquist radius (sqrt(0.27^2 + 0.27^2) = 0.382 > 0.281)!
        val srcW = 192
        val srcH = 192
        val dstW = 108
        val dstH = 108
        val diagFreq = 0.27
        val plane = FloatArray(srcW * srcH) { idx ->
            val x = idx % srcW
            val y = idx / srcW
            (128.0 + 96.0 * sin(2.0 * PI * diagFreq * (x + y))).toFloat()
        }

        val lanczosOut = ReaderScalingResampler.resamplePlane(
            plane, srcW, srcH, dstW, dstH, ReaderResampleFilter.LANCZOS3,
        )
        val ewaOut = ReaderScalingResampler.resamplePlane(
            plane, srcW, srcH, dstW, dstH, ReaderResampleFilter.EWA_ROBIDOUX,
        )

        fun interiorStd(buf: FloatArray): Double {
            val margin = 12
            var sum = 0.0
            var count = 0
            for (y in margin until dstH - margin) {
                for (x in margin until dstW - margin) {
                    sum += buf[y * dstW + x]
                    count++
                }
            }
            val mean = sum / count
            var sq = 0.0
            for (y in margin until dstH - margin) {
                for (x in margin until dstW - margin) {
                    val d = buf[y * dstW + x] - mean
                    sq += d * d
                }
            }
            return sqrt(sq / count)
        }

        val lanczosStd = interiorStd(lanczosOut)
        val ewaStd = interiorStd(ewaOut)
        assertTrue(
            ewaStd < lanczosStd * 0.5,
            "Radial EWA Robidoux (std=$ewaStd) must suppress 45-degree corner screentone far more " +
                "than separable Lanczos3 (std=$lanczosStd)",
        )
    }

    @Test
    fun cpuEwaScratchPlanBoundsExtremeVerticalShrinkAndCancelsPromptly() {
        // Extreme vertical shrink (2000x5000 -> 1x2 across 2 workers) previously allocated ~160 MB
        // in ring rows. Sizing policy must drop to single-row direct streaming (~8 KB/worker).
        val extreme = ReaderScalingResampler.resolveEwaScratchPlan(
            srcW = 2000,
            srcH = 5000,
            dstH = 2,
            workerCount = 2,
            dstW = 1,
        )
        assertTrue(extreme.useDirectStreamingFallback, "Extreme vertical shrink must use direct streaming fallback")
        assertEquals(1, extreme.ringRows)
        assertEquals(2000L * 4L + 32L, extreme.scratchBytesPerWorker)

        // 1024x1024 -> 1x1 includes auxiliary row tags/headers/metadata and exceeds 4 MiB in ring
        // mode, so it must also drop to bounded streaming (< 5 KB).
        val borderline = ReaderScalingResampler.resolveEwaScratchPlan(
            srcW = 1024,
            srcH = 1024,
            dstH = 1,
            workerCount = 1,
            dstW = 1,
        )
        assertTrue(borderline.useDirectStreamingFallback, "1024x1024 -> 1x1 must account for auxiliary arrays and switch to streaming")
        assertTrue(borderline.scratchBytesPerWorker < 8_192L)

        // 512x512 -> 1x1 stays in ring mode strictly below 4 MiB including auxiliary arrays.
        val ringSinglePixel = ReaderScalingResampler.resolveEwaScratchPlan(
            srcW = 512,
            srcH = 512,
            dstH = 1,
            workerCount = 1,
            dstW = 1,
        )
        assertTrue(!ringSinglePixel.useDirectStreamingFallback, "512x512 -> 1x1 should fit inside 4 MiB ring mode")
        assertTrue(ringSinglePixel.scratchBytesPerWorker <= ReaderScalingResampler.MAX_EWA_TOTAL_SCRATCH_BYTES)

        // Normal 2.5x shrink (2400x3400 -> 1080x1360 across 4 workers) stays in fast ring-buffer path
        // well under the 4 MiB total cap across all workers.
        val normal = ReaderScalingResampler.resolveEwaScratchPlan(
            srcW = 2400,
            srcH = 3400,
            dstH = 1360,
            workerCount = 4,
            dstW = 1080,
        )
        assertTrue(!normal.useDirectStreamingFallback)
        assertTrue(normal.scratchBytesPerWorker * 4L <= ReaderScalingResampler.MAX_EWA_TOTAL_SCRATCH_BYTES)

        // Regression 1 (Ring-buffer path): request cancellation on reading the FINAL distinct source
        // row (row 511) of 512x512 -> 1x1; the long single-column tap loop MUST abort instead of
        // finishing and returning a pixel.
        var ringCancelArmed = false
        var ringCancelled = false
        try {
            ReaderScalingResampler.resampleArgb8888FromRows(
                srcW = 512,
                srcH = 512,
                dstW = 1,
                dstH = 1,
                filter = ReaderResampleFilter.EWA_ROBIDOUX,
                readSourceRow = { sy, rowOut ->
                    rowOut.fill(0xFF808080.toInt())
                    if (sy == 511) ringCancelArmed = true
                },
                checkCancelled = {
                    if (ringCancelArmed) throw IllegalStateException("ring-cancelled-after-last-row")
                },
            )
        } catch (e: IllegalStateException) {
            ringCancelled = e.message == "ring-cancelled-after-last-row"
        }
        assertTrue(ringCancelled, "Ring-buffer EWA must cancel promptly after last source row on 512x512 -> 1x1")

        // Regression 2 (Streaming path): request cancellation on reading the FINAL distinct source
        // row (row 1023) of 1024x1024 -> 1x1; streaming loop MUST abort immediately instead of finishing.
        var streamCancelArmed = false
        var streamCancelled = false
        try {
            ReaderScalingResampler.resampleArgb8888FromRows(
                srcW = 1024,
                srcH = 1024,
                dstW = 1,
                dstH = 1,
                filter = ReaderResampleFilter.EWA_ROBIDOUX,
                readSourceRow = { sy, rowOut ->
                    rowOut.fill(0xFF808080.toInt())
                    if (sy == 1023) streamCancelArmed = true
                },
                checkCancelled = {
                    if (streamCancelArmed) throw IllegalStateException("stream-cancelled-after-last-row")
                },
            )
        } catch (e: IllegalStateException) {
            streamCancelled = e.message == "stream-cancelled-after-last-row"
        }
        assertTrue(streamCancelled, "Streaming EWA must cancel promptly after last source row on 1024x1024 -> 1x1")
    }

    @Test
    fun paddedTileResampleMatchesWholeImageAcrossInternalSeamForEwaAndLanczos3() {
        // Reproduces BOTH aligned (360x200 -> 200x111) AND odd-width / fractional-boundary
        // (360x200 -> 201x111, boundary at x = 100.5 -> rounded to 101) with a vertical black line
        // at x = 180 and a diagonal line crossing the seam. Stitched actual tile-sized buffers
        // (left 188x200, right 188x200) must match the whole-page reference on BOTH sides of the
        // boundary across Area, EWA Robidoux, and Lanczos3.
        val fullW = 360
        val fullH = 200
        val seamX = 180
        val pad = 8
        val full = IntArray(fullW * fullH) { idx ->
            val x = idx % fullW
            val y = idx / fullW
            if (x == seamX || kotlin.math.abs((x - 100) - y) <= 1) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }

        // Actual decoded tile-sized buffers with 8px internal seam padding.
        val leftBufW = seamX + pad
        val leftBuf = IntArray(leftBufW * fullH)
        val rightBufW = (fullW - seamX) + pad
        val rightBuf = IntArray(rightBufW * fullH)
        for (y in 0 until fullH) {
            full.copyInto(leftBuf, y * leftBufW, y * fullW, y * fullW + leftBufW)
            full.copyInto(rightBuf, y * rightBufW, y * fullW + (seamX - pad), y * fullW + fullW)
        }

        for (dstW in listOf(200, 201)) {
            val dstH = 111
            val toScreenX = dstW.toFloat() / fullW.toFloat()
            val leftDstW = kotlin.math.round(seamX * toScreenX).toInt()
            val rightDstW = dstW - leftDstW
            val leftSpanW = leftDstW / toScreenX
            val rightOriginOffsetX = (leftDstW / toScreenX) - seamX
            val rightSpanW = rightDstW / toScreenX

            for (filter in listOf(ReaderResampleFilter.AREA, ReaderResampleFilter.EWA_ROBIDOUX, ReaderResampleFilter.LANCZOS3)) {
                val wholeOut = ReaderScalingResampler.resampleArgb8888(full, fullW, fullH, dstW, dstH, filter)

                val leftPlan = ReaderScalingResampler.prepareArgbResample(
                    srcW = seamX,
                    srcH = fullH,
                    dstW = leftDstW,
                    dstH = dstH,
                    filter = filter,
                    padRight = pad,
                    srcOffsetX = 0f,
                    srcSpanW = leftSpanW,
                )
                val leftOut = IntArray(leftDstW * dstH)
                leftPlan.executeRowRange(0, dstH, leftOut, { sy, rowOut ->
                    leftBuf.copyInto(rowOut, 0, sy * leftBufW, (sy + 1) * leftBufW)
                })

                val rightPlan = ReaderScalingResampler.prepareArgbResample(
                    srcW = fullW - seamX,
                    srcH = fullH,
                    dstW = rightDstW,
                    dstH = dstH,
                    filter = filter,
                    padLeft = pad,
                    srcOffsetX = rightOriginOffsetX,
                    srcSpanW = rightSpanW,
                )
                val rightOut = IntArray(rightDstW * dstH)
                rightPlan.executeRowRange(0, dstH, rightOut, { sy, rowOut ->
                    rightBuf.copyInto(rowOut, 0, sy * rightBufW, (sy + 1) * rightBufW)
                })

                // Verify EVERY pixel across the stitched seam on BOTH sides (left last col & right first col)
                // and along the entire stitched image matches whole-image output within <= 1 LSB.
                var maxDiff = 0
                for (y in 0 until dstH) {
                    for (x in 0 until dstW) {
                        val wholePx = wholeOut[y * dstW + x]
                        val tilePx = if (x < leftDstW) {
                            leftOut[y * leftDstW + x]
                        } else {
                            rightOut[y * rightDstW + (x - leftDstW)]
                        }
                        val diff = kotlin.math.abs(((wholePx ushr 16) and 0xFF) - ((tilePx ushr 16) and 0xFF))
                        if (diff > maxDiff) maxDiff = diff
                    }
                }
                assertTrue(
                    maxDiff <= 1,
                    "$filter at dstW=$dstW: stitched padded tiles differed from whole image by $maxDiff LSB",
                )
            }
        }
    }

    @Test
    fun constantInkColorThroughVaryingAlphaPreservesExactColorUnderLanczosAlphaOvershoot() {
        // Constant neutral gray (#808080) and an unsaturated hue (#70889C) whose alpha steps
        // sharply from 0 -> 255. Lanczos3 negative lobes overshoot filtered alpha > 1.0 near the
        // step; recovering straight RGB from UNCLAMPED filtered alpha must keep RGB exact (#808080,
        // never shifting to #858585).
        val srcW = 64
        val srcH = 8
        val dstW = 36
        val dstH = 4
        val testColors = listOf(
            Triple(0x80, 0x80, 0x80),
            Triple(0x70, 0x88, 0x9C),
        )
        for ((cr, cg, cb) in testColors) {
            val opaque = (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
            val src = IntArray(srcW * srcH) { idx ->
                val x = idx % srcW
                if (x < srcW / 2) opaque else 0x00000000
            }
            for (filter in listOf(
                ReaderResampleFilter.LANCZOS3,
                ReaderResampleFilter.EWA_ROBIDOUX,
                ReaderResampleFilter.AREA,
            )) {
                val out = ReaderScalingResampler.resampleArgb8888(src, srcW, srcH, dstW, dstH, filter)
                for (px in out) {
                    val a = (px ushr 24) and 0xFF
                    if (a >= 16) {
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        assertTrue(
                            kotlin.math.abs(r - cr) <= 1 &&
                                kotlin.math.abs(g - cg) <= 1 &&
                                kotlin.math.abs(b - cb) <= 1,
                            "$filter shifted constant ink ($cr,$cg,$cb) to ($r,$g,$b) at alpha=$a",
                        )
                    }
                }
            }
        }
    }

    private fun edgeWidth10to90(row: FloatArray): Float {
        fun crossing(fraction: Float): Float {
            val target = 32f + 192f * fraction
            for (i in 0 until row.size - 1) {
                if (row[i] <= target && target < row[i + 1]) {
                    return i + (target - row[i]) / (row[i + 1] - row[i])
                }
            }
            error("Did not find $fraction crossing")
        }
        return crossing(0.9f) - crossing(0.1f)
    }

    private fun contrastTransferPercent(row: FloatArray, nominalAmplitude: Double): Double {
        val start = 16
        val end = row.size - 16
        val count = end - start
        var sum = 0.0
        for (i in start until end) sum += row[i]
        val mean = sum / count
        var sq = 0.0
        for (i in start until end) {
            val d = row[i] - mean
            sq += d * d
        }
        val std = sqrt(sq / count)
        return std * sqrt(2.0) / nominalAmplitude * 100.0
    }
}
