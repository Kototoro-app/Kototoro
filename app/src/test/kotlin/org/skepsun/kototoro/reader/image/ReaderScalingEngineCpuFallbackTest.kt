package org.skepsun.kototoro.reader.image

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.ReaderResampleFilter
import org.skepsun.kototoro.reader.ui.scaling.ReaderScalingResampler
import org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode

class ReaderScalingEngineCpuFallbackTest {

    @Test
    fun `forced CPU bicubic fallback requests physical target at 1x and 2x zoom while drawing into layout rect`() {
        val scalingConfig = ReaderScalingConfig(upsampling = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING)

        // 1x: 300x300 source into 600x600 layout at canvasScale = 1f -> requests 600x600 physical target.
        run {
            val source = mockk<ImageBitmap>(relaxed = true) {
                every { width } returns 300
                every { height } returns 300
            }
            val cached600 = mockk<ImageBitmap>(relaxed = true) {
                every { width } returns 600
                every { height } returns 600
            }
            val cache = mockk<ReaderScaledBitmapCache>(relaxed = true) {
                every {
                    getOrSchedule(
                        source = source,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(300, 300),
                        dstWidth = 600,
                        dstHeight = 600,
                        filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                    )
                } returns cached600
            }
            val drawScope = mockk<DrawScope>(relaxed = true)

            drawScope.drawScaledReaderImage(
                image = source,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(300, 300),
                dstOffset = IntOffset(10, 20),
                dstSize = IntSize(600, 600),
                colorFilter = null,
                scalingConfig = scalingConfig,
                scaledCache = cache,
                isInteracting = false,
                canvasScale = 1f,
                forceCpuBicubicFallback = true,
            )

            verify(exactly = 1) {
                cache.getOrSchedule(
                    source = source,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(300, 300),
                    dstWidth = 600,
                    dstHeight = 600,
                    filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                )
            }
            verify(exactly = 1) {
                drawScope.drawImage(
                    image = cached600,
                    srcOffset = any(),
                    srcSize = any(),
                    dstOffset = IntOffset(10, 20),
                    dstSize = IntSize(600, 600),
                    alpha = any(),
                    style = any(),
                    colorFilter = null,
                    blendMode = any(),
                    filterQuality = FilterQuality.None,
                )
            }
        }

        // 2x zoom: 600x600 source into 600x600 layout at canvasScale = 2f -> MUST request 1200x1200 physical target,
        // NOT 600x600, while still drawing into the 600x600 layout rectangle!
        run {
            val source = mockk<ImageBitmap>(relaxed = true) {
                every { width } returns 600
                every { height } returns 600
            }
            val cached1200 = mockk<ImageBitmap>(relaxed = true) {
                every { width } returns 1200
                every { height } returns 1200
            }
            val cache = mockk<ReaderScaledBitmapCache>(relaxed = true) {
                every {
                    getOrSchedule(
                        source = source,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(600, 600),
                        dstWidth = 1200,
                        dstHeight = 1200,
                        filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                    )
                } returns cached1200
            }
            val drawScope = mockk<DrawScope>(relaxed = true)

            drawScope.drawScaledReaderImage(
                image = source,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(600, 600),
                dstOffset = IntOffset(10, 20),
                dstSize = IntSize(600, 600),
                colorFilter = null,
                scalingConfig = scalingConfig,
                scaledCache = cache,
                isInteracting = false,
                canvasScale = 2f,
                forceCpuBicubicFallback = true,
            )

            verify(exactly = 1) {
                cache.getOrSchedule(
                    source = source,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(600, 600),
                    dstWidth = 1200,
                    dstHeight = 1200,
                    filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
                )
            }
            verify(exactly = 0) {
                cache.getOrSchedule(
                    source = any(),
                    srcOffset = any(),
                    srcSize = any(),
                    dstWidth = 600,
                    dstHeight = 600,
                    filter = any(),
                )
            }
            verify(exactly = 1) {
                drawScope.drawImage(
                    image = cached1200,
                    srcOffset = any(),
                    srcSize = any(),
                    dstOffset = IntOffset(10, 20),
                    dstSize = IntSize(600, 600),
                    alpha = any(),
                    style = any(),
                    colorFilter = null,
                    blendMode = any(),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }

    @Test
    fun `CPU bicubic anti-ringing enlargement produces target dimensions and interpolated diagonal pixels distinct from nearest`() {
        for ((srcEdge, scale) in listOf(32 to 2f, 64 to 2f)) {
            val target = resolvePhysicalResampleTarget(IntSize(srcEdge, srcEdge), scale)
            assertEquals(srcEdge * 2, target.width)
            assertEquals(srcEdge * 2, target.height)

            // Crisp 1px black diagonal on pure white (binary 0 or 255 only).
            val black = (0xFF shl 24)
            val white = (0xFF shl 24) or (0xFF shl 16) or (0xFF shl 8) or 0xFF
            val src = IntArray(srcEdge * srcEdge) { idx ->
                val x = idx % srcEdge
                val y = idx / srcEdge
                if (x == y) black else white
            }

            val out = ReaderScalingResampler.resampleArgb8888(
                src = src,
                srcW = srcEdge,
                srcH = srcEdge,
                dstW = target.width,
                dstH = target.height,
                filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            )
            assertEquals(target.width * target.height, out.size)

            // Nearest-neighbour pixel doubling can ONLY produce 0 or 255.
            // Anti-ringing bicubic must produce smooth intermediate grayscale transitions along the diagonal.
            val intermediateGrayCount = out.count { argb ->
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                r == g && g == b && r in 20..235
            }
            assertTrue(
                intermediateGrayCount >= srcEdge,
                "Expected interpolated diagonal gray pixels (>=$srcEdge) for ${srcEdge}x$srcEdge -> " +
                    "${target.width}x${target.height}, got $intermediateGrayCount",
            )
        }
    }

    @Test
    fun `upsampling with DEFAULT mode preserves caller defaultFilterQuality None when only downsampling is enabled`() {
        val scalingConfig = ReaderScalingConfig(
            upsampling = ReaderUpsamplingMode.DEFAULT,
            downsampling = ReaderDownsamplingMode.LANCZOS3,
        )
        val source = mockk<ImageBitmap>(relaxed = true) {
            every { width } returns 200
            every { height } returns 200
        }
        val cache = mockk<ReaderScaledBitmapCache>(relaxed = true)
        val drawScope = mockk<DrawScope>(relaxed = true)

        drawScope.drawScaledReaderImage(
            image = source,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(200, 200),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(400, 400),
            colorFilter = null,
            scalingConfig = scalingConfig,
            scaledCache = cache,
            isInteracting = false,
            canvasScale = 1f,
            defaultFilterQuality = FilterQuality.None,
        )

        verify(exactly = 0) {
            cache.getOrSchedule(any(), any(), any(), any(), any(), any())
        }
        verify(exactly = 1) {
            drawScope.drawImage(
                image = source,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(200, 200),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(400, 400),
                alpha = any(),
                style = any(),
                colorFilter = null,
                blendMode = any(),
                filterQuality = FilterQuality.None,
            )
        }
    }
}
