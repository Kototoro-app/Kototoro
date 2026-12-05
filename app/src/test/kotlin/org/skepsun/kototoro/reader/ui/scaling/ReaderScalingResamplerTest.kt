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
        assertEquals(0.0f, resolveLodResolutionTolerance(ReaderDownsamplingMode.LANCZOS3), 1e-6f)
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
        for (filter in listOf(ReaderResampleFilter.LANCZOS3, ReaderResampleFilter.AREA, ReaderResampleFilter.BICUBIC_ANTI_RINGING)) {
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
        for (filter in listOf(ReaderResampleFilter.AREA, ReaderResampleFilter.LANCZOS3, ReaderResampleFilter.BILINEAR)) {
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
        for (filter in listOf(ReaderResampleFilter.AREA, ReaderResampleFilter.LANCZOS3, ReaderResampleFilter.BICUBIC_ANTI_RINGING)) {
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
