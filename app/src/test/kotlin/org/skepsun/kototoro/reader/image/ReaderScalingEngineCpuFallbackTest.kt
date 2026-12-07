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
                        scheduleOnMiss = true,
                        sampleOffset = IntOffset.Zero,
                        sampleSize = IntSize(300, 300),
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
                    scheduleOnMiss = true,
                    sampleOffset = IntOffset.Zero,
                    sampleSize = IntSize(300, 300),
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
                        scheduleOnMiss = true,
                        sampleOffset = IntOffset.Zero,
                        sampleSize = IntSize(600, 600),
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
                    scheduleOnMiss = true,
                    sampleOffset = IntOffset.Zero,
                    sampleSize = IntSize(600, 600),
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
                    scheduleOnMiss = any(),
                    sampleOffset = any(),
                    sampleSize = any(),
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
            cache.getOrSchedule(any(), any(), any(), any(), any(), any(), any(), any(), any())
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

    @Test
    fun `resolveDownsamplingExecutionPath enforces API level, ratio caps, and anisotropic max axis`() {
        // DEFAULT always routes to DEFAULT regardless of API or ratio.
        assertEquals(
            DownsamplingExecutionPath.DEFAULT,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.DEFAULT, 1920f, 2700f, 1080f, 1519f, apiLevel = 35),
        )

        // Pre-API-33 and forced CPU fallback always route to CPU_CACHE_WITH_DEFAULT_INTERIM.
        for (mode in listOf(ReaderDownsamplingMode.AREA, ReaderDownsamplingMode.EWA_ROBIDOUX, ReaderDownsamplingMode.LANCZOS3)) {
            assertEquals(
                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM,
                resolveDownsamplingExecutionPath(mode, 1920f, 2700f, 1080f, 1519f, apiLevel = 32),
            )
            assertEquals(
                DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM,
                resolveDownsamplingExecutionPath(
                    mode, 1920f, 2700f, 1080f, 1519f, apiLevel = 35, forceCpuDownsamplingFallback = true,
                ),
            )
        }

        // AREA GPU ceiling at 4.0x.
        assertEquals(
            DownsamplingExecutionPath.GPU_AREA,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.AREA, 4000f, 4000f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.AREA, 4010f, 4000f, 1000f, 1000f, apiLevel = 33),
        )

        // EWA_ROBIDOUX GPU ceiling at 2.0x, GPU Area interim up to 4.0x, default interim above 4.0x.
        assertEquals(
            DownsamplingExecutionPath.GPU_EWA_ROBIDOUX,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.EWA_ROBIDOUX, 2000f, 2000f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.EWA_ROBIDOUX, 2010f, 2000f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.EWA_ROBIDOUX, 4000f, 4000f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.EWA_ROBIDOUX, 4010f, 4000f, 1000f, 1000f, apiLevel = 33),
        )

        // LANCZOS3 GPU ceiling at 1.5x, GPU Area interim up to 4.0x, default interim above 4.0x.
        assertEquals(
            DownsamplingExecutionPath.GPU_LANCZOS3,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.LANCZOS3, 1500f, 1500f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.LANCZOS3, 1510f, 1500f, 1000f, 1000f, apiLevel = 33),
        )
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_DEFAULT_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.LANCZOS3, 4010f, 4000f, 1000f, 1000f, apiLevel = 33),
        )

        // Anisotropic safety: larger axis governs ceiling.
        assertEquals(
            DownsamplingExecutionPath.CPU_CACHE_WITH_GPU_AREA_INTERIM,
            resolveDownsamplingExecutionPath(ReaderDownsamplingMode.EWA_ROBIDOUX, 1500f, 2100f, 1000f, 1000f, apiLevel = 33),
        )
    }

    @Test
    fun `CPU downsampling fallback serves existing cache hits during interaction without scheduling on miss`() {
        val scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3)
        val source = mockk<ImageBitmap>(relaxed = true) {
            every { width } returns 2000
            every { height } returns 2000
        }
        val cached1000 = mockk<ImageBitmap>(relaxed = true) {
            every { width } returns 1000
            every { height } returns 1000
        }
        val cache = mockk<ReaderScaledBitmapCache>(relaxed = true) {
            every {
                getOrSchedule(
                    source = source,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(2000, 2000),
                    dstWidth = 1000,
                    dstHeight = 1000,
                    filter = ReaderResampleFilter.LANCZOS3,
                    scheduleOnMiss = false,
                    sampleOffset = IntOffset.Zero,
                    sampleSize = IntSize(2000, 2000),
                )
            } returns cached1000
        }
        val drawScope = mockk<DrawScope>(relaxed = true)

        drawScope.drawScaledReaderImage(
            image = source,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(2000, 2000),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(1000, 1000),
            colorFilter = null,
            scalingConfig = scalingConfig,
            scaledCache = cache,
            isInteracting = true,
            canvasScale = 1f,
            forceCpuDownsamplingFallback = true,
        )

        verify(exactly = 1) {
            cache.getOrSchedule(
                source = source,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(2000, 2000),
                dstWidth = 1000,
                dstHeight = 1000,
                filter = ReaderResampleFilter.LANCZOS3,
                scheduleOnMiss = false,
                sampleOffset = IntOffset.Zero,
                sampleSize = IntSize(2000, 2000),
            )
        }
        verify(exactly = 1) {
            drawScope.drawImage(
                image = cached1000,
                srcOffset = any(),
                srcSize = any(),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(1000, 1000),
                alpha = any(),
                style = any(),
                colorFilter = null,
                blendMode = any(),
                filterQuality = FilterQuality.None,
            )
        }
    }

    @Test
    fun `TiledPageDrawMath exposes internal seam padding while clamping real page, trim, split, and rotated edges`() {
        // 1) Cropped page (encoded 1200x2000, contentRect [100, 100, 1100, 1900] -> 1000x1800) split into
        //    500x900 tiles with 8px seam padding.
        val geom = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
            encodedSize = org.skepsun.kototoro.reader.core.IntSize(1200, 2000),
            contentRect = org.skepsun.kototoro.reader.core.IntRect(100, 100, 1100, 1900),
        )
        val grid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(1L),
            geometry = geom,
            split = org.skepsun.kototoro.reader.image.TileSplit.NONE,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(500, 900),
            sampleSize = 1,
            seamPaddingPx = 8,
        )
        val tiles = grid.allTiles()
        // Top-left tile: top and left are real trim edges (must clamp to srcOffset),
        // right and bottom are internal seams (must expose +8px padding!).
        val topLeft = tiles.first { it.logicalRect.left == 0 && it.logicalRect.top == 0 }
        val tlParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = grid,
            spec = topLeft,
            tileBitmapWidth = topLeft.decodeRegion.width,
            tileBitmapHeight = topLeft.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = 0.5f,
            toScreenY = 0.5f,
        )!!
        assertEquals(tlParams.srcOffset.x, tlParams.sampleOffset.x, "Trimmed left edge must not expose margin pixels")
        assertEquals(tlParams.srcOffset.y, tlParams.sampleOffset.y, "Trimmed top edge must not expose margin pixels")
        assertEquals(tlParams.srcSize.width + 8, tlParams.sampleSize.width, "Internal right seam must expose +8px padding")
        assertEquals(tlParams.srcSize.height + 8, tlParams.sampleSize.height, "Internal bottom seam must expose +8px padding")

        // Bottom-right tile: left and top are internal seams (+8px), right and bottom are real trim edges (0px).
        val bottomRight = tiles.first { it.logicalRect.left > 0 && it.logicalRect.top > 0 }
        val brParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = grid,
            spec = bottomRight,
            tileBitmapWidth = bottomRight.decodeRegion.width,
            tileBitmapHeight = bottomRight.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = 0.5f,
            toScreenY = 0.5f,
        )!!
        assertEquals(brParams.srcOffset.x - 8, brParams.sampleOffset.x, "Internal left seam must expose -8px padding")
        assertEquals(brParams.srcOffset.y - 8, brParams.sampleOffset.y, "Internal top seam must expose -8px padding")
        assertEquals(
            brParams.srcOffset.x + brParams.srcSize.width,
            brParams.sampleOffset.x + brParams.sampleSize.width,
            "Real right edge must not bleed into trimmed margin",
        )
        assertEquals(
            brParams.srcOffset.y + brParams.srcSize.height,
            brParams.sampleOffset.y + brParams.sampleSize.height,
            "Real bottom edge must not bleed into trimmed margin",
        )

        // 2) Split RIGHT page: left edge is the split spine — must clamp strictly to srcOffset.x (never bleed left half).
        val splitGrid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(2L),
            geometry = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
                encodedSize = org.skepsun.kototoro.reader.core.IntSize(2000, 1000),
            ),
            split = org.skepsun.kototoro.reader.image.TileSplit.RIGHT,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(500, 500),
            sampleSize = 1,
            seamPaddingPx = 8,
        )
        val splitSpineTile = splitGrid.allTiles().first { it.logicalRect.left == 0 && it.logicalRect.top == 0 }
        val splitOriginX = splitGrid.contentLogicalSize.width - splitGrid.pageSize.width
        val splitParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = splitGrid,
            spec = splitSpineTile,
            tileBitmapWidth = splitSpineTile.decodeRegion.width,
            tileBitmapHeight = splitSpineTile.decodeRegion.height,
            splitOriginX = splitOriginX,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = 0.5f,
            toScreenY = 0.5f,
        )!!
        assertEquals(splitParams.srcOffset.x, splitParams.sampleOffset.x, "Split spine must never sample across into left half")
        assertEquals(splitParams.srcSize.width + 8, splitParams.sampleSize.width, "Internal right seam inside split half must expose +8px")

        // 3) Explicitly 90-degree rotated rectangular page (encoded 400x600 -> logical 600x400) split into
        //    300x200 logical tiles: internal seams expose +8px padding in encoded space while real page edges clamp.
        val rotGeom = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
            encodedSize = org.skepsun.kototoro.reader.core.IntSize(400, 600),
            orientationDegrees = 90,
        )
        val rotGrid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(3L),
            geometry = rotGeom,
            split = org.skepsun.kototoro.reader.image.TileSplit.NONE,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(300, 200),
            sampleSize = 1,
            seamPaddingPx = 8,
        )
        val rotTopLeft = rotGrid.allTiles().first { it.logicalRect.left == 0 && it.logicalRect.top == 0 }
        val rotParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = rotGrid,
            spec = rotTopLeft,
            tileBitmapWidth = rotTopLeft.decodeRegion.width,
            tileBitmapHeight = rotTopLeft.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = 0.5f,
            toScreenY = 0.5f,
        )!!
        // Under 90° rotation, logical top [0..200] -> encoded left [0..200] (real edge at encLeft=0, internal at encRight=200),
        // and logical left [0..300] -> encoded bottom [300..600] (internal at encTop=300, real edge at encBottom=600).
        assertEquals(rotParams.srcOffset.x, rotParams.sampleOffset.x, "90° rotated real logical top (encLeft=0) must clamp")
        assertEquals(rotParams.srcSize.width + 8, rotParams.sampleSize.width, "90° rotated internal logical bottom seam (encRight) must expose +8px")
        assertEquals(rotParams.srcOffset.y - 8, rotParams.sampleOffset.y, "90° rotated internal logical right seam (encTop) must expose -8px")
        assertEquals(
            rotParams.srcOffset.y + rotParams.srcSize.height,
            rotParams.sampleOffset.y + rotParams.sampleSize.height,
            "90° rotated real logical left edge (encBottom=600) must clamp",
        )

        // 4) Odd-width output (360 -> 201) + fractional pan (screenLeft = 0.37f): continuous srcOriginX
        //    and srcSpanWidth must preserve the exact whole-page scale (360 / 201) across both tiles,
        //    and CacheKey must distinguish subpixel srcOriginX phases.
        val oddGrid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(4L),
            geometry = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
                encodedSize = org.skepsun.kototoro.reader.core.IntSize(360, 200),
            ),
            split = org.skepsun.kototoro.reader.image.TileSplit.NONE,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(180, 200),
            sampleSize = 1,
            seamPaddingPx = 8,
        )
        val leftSpec = oddGrid.allTiles().first { it.logicalRect.left == 0 }
        val rightSpec = oddGrid.allTiles().first { it.logicalRect.left == 180 }
        val toScreenOdd = 201f / 360f
        val leftOdd = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = oddGrid,
            spec = leftSpec,
            tileBitmapWidth = leftSpec.decodeRegion.width,
            tileBitmapHeight = leftSpec.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0.37f,
            screenTop = 0f,
            toScreenX = toScreenOdd,
            toScreenY = 111f / 200f,
        )!!
        val rightOdd = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = oddGrid,
            spec = rightSpec,
            tileBitmapWidth = rightSpec.decodeRegion.width,
            tileBitmapHeight = rightSpec.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0.37f,
            screenTop = 0f,
            toScreenX = toScreenOdd,
            toScreenY = 111f / 200f,
        )!!
        val expectedScale = 360f / 201f
        assertEquals(expectedScale, leftOdd.srcSpanWidth / leftOdd.dstSize.width, 1e-4f)
        assertEquals(expectedScale, rightOdd.srcSpanWidth / rightOdd.dstSize.width, 1e-4f)
        assertEquals(leftOdd.dstOffset.x + leftOdd.dstSize.width, rightOdd.dstOffset.x, "Tiles must abut with zero gap")
        // Verify continuous seam continuity in page coordinates: right tile start == left tile end.
        val leftEndInPage = leftOdd.srcOriginX + leftOdd.srcSpanWidth
        val rightStartInPage = (180 - 8) + rightOdd.srcOriginX
        assertEquals(leftEndInPage, rightStartInPage, 1e-3f)

        // CacheKey must distinguish subpixel phase shifts.
        val keyA = ReaderScaledBitmapCache.CacheKey(
            bitmapToken = 1L,
            bitmapGenerationId = 1,
            srcLeft = 8,
            srcTop = 0,
            srcWidth = 180,
            srcHeight = 200,
            sampleLeft = 0,
            sampleTop = 0,
            sampleWidth = 188,
            sampleHeight = 200,
            dstWidth = 100,
            dstHeight = 111,
            filter = ReaderResampleFilter.EWA_ROBIDOUX,
            srcOriginXBits = ReaderScaledBitmapCache.canonicalFloatBits(8.0f),
            srcSpanWidthBits = ReaderScaledBitmapCache.canonicalFloatBits(180.0f),
        )
        val keyB = keyA.copy(
            srcOriginXBits = ReaderScaledBitmapCache.canonicalFloatBits(8.895522f),
            srcSpanWidthBits = ReaderScaledBitmapCache.canonicalFloatBits(179.10448f),
        )
        assertTrue(keyA != keyB, "CacheKey must include continuous subpixel source offset/span")
    }

    @Test
    fun computeTileDrawParamsPreservesContinuousScaleForClampedOnePxSliver() {
        // Rightmost 1 px tile sliver at toScreenX = 0.3f: tileScreenLeft = 54.1 -> dstLeft = 54,
        // tileScreenRight = 54.4 -> dstRight = 54, clamped to dstW = 1. The continuous source span
        // must match dstW / toScreenX (~3.333 px), NOT collapse to 1e-4f and trigger UPSAMPLING.
        val grid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(5L),
            geometry = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
                encodedSize = org.skepsun.kototoro.reader.core.IntSize(181, 200),
            ),
            split = org.skepsun.kototoro.reader.image.TileSplit.NONE,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(180, 200),
            sampleSize = 1,
            seamPaddingPx = 8,
        )
        val sliverSpec = grid.allTiles().first { it.logicalRect.left == 180 }
        val toScreen = 0.3f
        val params = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = grid,
            spec = sliverSpec,
            tileBitmapWidth = sliverSpec.decodeRegion.width,
            tileBitmapHeight = sliverSpec.decodeRegion.height,
            splitOriginX = 0,
            screenLeft = 0.1f,
            screenTop = 0f,
            toScreenX = toScreen,
            toScreenY = toScreen,
        )!!
        assertEquals(1, params.dstSize.width)
        assertEquals(1f / toScreen, params.srcSpanWidth / params.dstSize.width, 1e-4f)
        assertEquals(
            org.skepsun.kototoro.reader.ui.scaling.ReaderScalingDirection.DOWNSAMPLING,
            org.skepsun.kototoro.reader.ui.scaling.resolveReaderScalingDirection(
                srcWidth = params.srcSpanWidth,
                srcHeight = params.srcSpanHeight,
                dstWidth = params.dstSize.width.toFloat(),
                dstHeight = params.dstSize.height.toFloat(),
            ),
        )
    }
}
