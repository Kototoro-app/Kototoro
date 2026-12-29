package org.skepsun.kototoro.reader.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.core.IntRect
import org.skepsun.kototoro.reader.core.IntSize
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.resolveReaderDecodeBudget

class DecodePlannerTest {

    private val planner = DecodePlanner()

    @Test
    fun `standard page resolves to Single plan with hardware allocator`() {
        val pageId = PageId(1L)
        val metadata = ImageSourceMetadata(size = IntSize(800, 1440), mimeType = "image/jpeg")

        val plan = planner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            cameraScale = 1.0f,
            capabilities = RendererCapabilities.Resolved(maxDrawableWidthPx = 4096, maxDrawableHeightPx = 4096),
        )

        assertTrue(plan is DecodePlan.Single)
        val single = plan as DecodePlan.Single
        assertEquals(IntSize(800, 1440), single.originalSize)
        assertEquals(DecodeAllocatorPolicy.HARDWARE, single.allocatorPolicy)
        assertEquals(800L * 1440L * 4L, single.estimatedResidentCostBytes)
    }

    @Test
    fun `large high-res manga page downsampled to SampledSingle without tiling`() {
        val pageId = PageId(2L)
        // High-res scan: 4000x6000 (exceeds 4096 if unscaled)
        val metadata = ImageSourceMetadata(size = IntSize(4000, 6000), mimeType = "image/png")

        val plan = planner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1000,
            viewportHeight = 1500,
            cameraScale = 1.0f,
            capabilities = RendererCapabilities.Resolved(maxDrawableWidthPx = 4096, maxDrawableHeightPx = 4096),
        )

        // 4000px on 1000px display -> sampleSize 4 -> target 1000x1500
        assertTrue(plan is DecodePlan.SampledSingle)
        val sampled = plan as DecodePlan.SampledSingle
        assertEquals(4, sampled.sampleSize)
        assertEquals(IntSize(1000, 1500), sampled.targetSize)
        assertEquals(DecodeAllocatorPolicy.HARDWARE, sampled.allocatorPolicy)
        assertEquals(1000L * 1500L * 4L, sampled.estimatedResidentCostBytes)
    }

    @Test
    fun `ultra-long webtoon strip triggers Tiled plan with bounded working set`() {
        val pageId = PageId(3L)
        // Extreme webtoon: 800 x 32,000 (height drastically exceeds 4096 texture limit)
        val metadata = ImageSourceMetadata(size = IntSize(800, 32000), mimeType = "image/jpeg")

        val plan = planner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            cameraScale = 1.0f,
            capabilities = RendererCapabilities.Resolved(maxDrawableWidthPx = 4096, maxDrawableHeightPx = 4096),
        )

        assertTrue(plan is DecodePlan.Tiled)
        val tiled = plan as DecodePlan.Tiled
        assertEquals(800, tiled.tileDimension.width)
        // Strip height should be bounded
        assertTrue(tiled.tileDimension.height in 512..2048)
        // Overview LOD must downsample 32000px under 4096px limit
        val overviewH = 32000 / tiled.overviewLod.sampleSize
        assertTrue(overviewH <= 4096)
        // Working set is bounded (not 800*32000*4 = 102.4 MB!)
        assertTrue(tiled.estimatedWorkingSetBytes <= 64L * 1024L * 1024L)
    }

    @Test
    fun `animated image stays out of Tiled path with proper fallback`() {
        val pageId = PageId(4L)
        // Normal animated gif
        val normalAnimated = ImageSourceMetadata(size = IntSize(500, 500), isAnimated = true)
        val planNormal = planner.plan(
            pageId = pageId,
            metadata = normalAnimated,
            viewportWidth = 1080,
            viewportHeight = 2400,
        )
        assertTrue(planNormal is DecodePlan.AnimatedSingle)
        assertEquals(AnimatedFallback.NativeAnimated, (planNormal as DecodePlan.AnimatedSingle).fallback)

        // Oversized animated image exceeding 4096 limit
        val oversizedAnimated = ImageSourceMetadata(size = IntSize(800, 10000), isAnimated = true)
        val planOversized = planner.plan(
            pageId = pageId,
            metadata = oversizedAnimated,
            viewportWidth = 1080,
            viewportHeight = 2400,
        )
        assertTrue(planOversized is DecodePlan.AnimatedSingle)
        assertEquals(AnimatedFallback.UnsupportedTooLarge, (planOversized as DecodePlan.AnimatedSingle).fallback)
    }

    @Test
    fun `respects dynamic RendererCapabilities and safety cap`() {
        val pageId = PageId(5L)
        val metadata = ImageSourceMetadata(size = IntSize(800, 3000))

        // On a restricted canvas (max height 2048): 800x3000 exceeds 2048 -> Tiled
        val restrictedPlan = planner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            capabilities = RendererCapabilities.Resolved(maxDrawableWidthPx = 2048, maxDrawableHeightPx = 2048),
        )
        assertTrue(restrictedPlan is DecodePlan.Tiled)

        // On a high-end canvas (max height 8192): 800x3000 fits safely -> Single
        val highEndPlanner = DecodePlanner(tilePolicy = TilePolicy(safetyDimensionLimitPx = 8192))
        val highEndPlan = highEndPlanner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            capabilities = RendererCapabilities.Resolved(maxDrawableWidthPx = 8192, maxDrawableHeightPx = 8192),
        )
        assertTrue(highEndPlan is DecodePlan.Single)
    }

    @Test
    fun `a mid-zoom oversized page stays one sampled bitmap instead of tiling`() {
        // The fit-height cliff: a 6000x9000 page at a 1.44x camera resolves to sampleSize 2, i.e. a
        // 3000x4500 decode. With a 4096 safety ceiling that decode was rejected as too big and the
        // page fell into the tiled path, which paints many textures every frame (452ms CPU P99 on
        // device). It fits memory at 54MB, so the ceiling is what decided it.
        val plan = DecodePlanner().plan(
            pageId = PageId(7L),
            metadata = ImageSourceMetadata(size = IntSize(6000, 9000)),
            viewportWidth = 1280,
            viewportHeight = 2772,
            cameraScale = 1.444f,
        )

        assertTrue(plan is DecodePlan.SampledSingle, "expected a sampled decode, got $plan")
        assertEquals(2, (plan as DecodePlan.SampledSingle).sampleSize)
    }

    @Test
    fun `genuinely too-large decodes still tile`() {
        // At 4x the plan needs level zero: 6000x9000 is 216MB, past the 64MB working set, so tiling
        // stays correct there. (At 2.5x the drawing-density tolerance resolves sampleSize 2, which
        // fits as one bitmap - that is the case the ceiling change deliberately enables.)
        val plan = DecodePlanner().plan(
            pageId = PageId(8L),
            metadata = ImageSourceMetadata(size = IntSize(6000, 9000)),
            viewportWidth = 1280,
            viewportHeight = 2772,
            cameraScale = 4f,
        )

        assertTrue(plan is DecodePlan.Tiled, "expected tiling, got $plan")
    }

    @Test
    fun `tiled lattice stays at the preferred tile edge for a 2D page`() {
        // Telephoto-sized tiles (imageSize * sampleSize / baseSampleSize) were implemented and
        // measured on device, and lost: level-zero tiles of 1500x2250 cut the painted tile count
        // 43 -> 12 per layer and decode requests 282 -> 191 at 2x, but CPU P99 rose 12.1 -> 29.8ms,
        // resident tiles 293 -> 424MB and GPU 385 -> 554MB, because a frame's texture-upload spike
        // grows with the unit. Textures stay small; the lattice stays fixed.
        val plan = DecodePlanner().plan(
            pageId = PageId(9L),
            metadata = ImageSourceMetadata(size = IntSize(6000, 9000)),
            viewportWidth = 1280,
            viewportHeight = 2772,
            cameraScale = 4f,
        )

        assertTrue(plan is DecodePlan.Tiled, "expected tiling, got $plan")
        val tiled = plan as DecodePlan.Tiled
        assertEquals(1, tiled.lod.sampleSize, "level zero is the 1:1 level")
        assertEquals(IntSize(1024, 1024), tiled.tileDimension)
    }

    @Test
    fun `tile cost is the decoded size, not the logical coverage`() {
        // A strip tile at a coarse level covers 2048x512 of page but decodes to 1024x256: charging
        // the logical rectangle tells the residency ledger a 1MB bitmap costs 4MB, and the working
        // set estimate then overstates what the tiled path holds.
        val plan = DecodePlanner().plan(
            pageId = PageId(10L),
            metadata = ImageSourceMetadata(size = IntSize(2048, 20000)),
            viewportWidth = 800,
            viewportHeight = 1600,
            cameraScale = 1f,
        )

        assertTrue(plan is DecodePlan.Tiled, "expected tiling, got $plan")
        val tiled = plan as DecodePlan.Tiled
        assertEquals(2, tiled.lod.sampleSize)
        assertEquals(IntSize(2048, 512), tiled.tileDimension)
        assertEquals(1024L * 256L * 4L, tiled.estimatedTileBytes)
    }

    @Test
    fun `split double page evaluates logical half correctly`() {
        val pageId = PageId(6L)
        // 2000x1500 split into left half (1000x1500)
        val metadata = ImageSourceMetadata(size = IntSize(2000, 1500))
        val splitLeft = ImageSourceGeometry(
            encodedSize = IntSize(2000, 1500),
            contentRect = IntRect.fromLtwh(0, 0, 1000, 1500),
        )

        val plan = planner.plan(
            pageId = pageId,
            metadata = metadata,
            geometry = splitLeft,
            viewportWidth = 1000,
            viewportHeight = 1500,
        )

        assertTrue(plan is DecodePlan.Single)
        assertEquals(IntSize(1000, 1500), (plan as DecodePlan.Single).originalSize)
    }

    @Test
    fun `bounded full-decode headroom budgets actual encoded dimensions and resident working set`() {
        val pageId = PageId(11L)
        val metadata = ImageSourceMetadata(size = IntSize(2400, 3400))

        // Default planner (maxFullDecodePixels = 0L): 2400 / 1080 = 2.22 -> sampleSize = 2.
        val defaultPlan = DecodePlanner(
            lodPolicy = ReaderLodPolicy(resolutionToleranceFraction = 0f),
        ).plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2520,
        )
        assertTrue(defaultPlan is DecodePlan.SampledSingle, "expected SampledSingle by default, got $defaultPlan")
        assertEquals(2, (defaultPlan as DecodePlan.SampledSingle).sampleSize)

        // Custom downsampling headroom (9 MP cap): uncropped 2400x3400 = 8.16 MP (32.64 MB) fits in 64 MB budget.
        val headroomPlanner = DecodePlanner(
            lodPolicy = ReaderLodPolicy(resolutionToleranceFraction = 0f),
            maxFullDecodePixels = 9_000_000L,
        )
        val headroomPlan = headroomPlanner.plan(
            pageId = pageId,
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2520,
        )
        assertTrue(headroomPlan is DecodePlan.Single, "expected Single within 9 MP headroom, got $headroomPlan")
        assertEquals(IntSize(2400, 3400), (headroomPlan as DecodePlan.Single).originalSize)

        // Cropped 4800x6800 page with a 2400x3400 contentRect: decoder allocates full 4800x6800 (130.6 MB)
        // before trimming, so it MUST NOT be promoted to Single.
        val croppedBigMeta = ImageSourceMetadata(size = IntSize(4800, 6800))
        val croppedBigGeom = ImageSourceGeometry(
            encodedSize = IntSize(4800, 6800),
            contentRect = IntRect.fromLtwh(1200, 1700, 2400, 3400),
        )
        val croppedPlan = headroomPlanner.plan(
            pageId = PageId(13L),
            metadata = croppedBigMeta,
            geometry = croppedBigGeom,
            viewportWidth = 1080,
            viewportHeight = 2520,
        )
        assertTrue(croppedPlan is DecodePlan.SampledSingle, "cropped 4800x6800 must NOT promote to Single, got $croppedPlan")
        assertEquals(2, (croppedPlan as DecodePlan.SampledSingle).sampleSize)

        // Multi-page working-set check: two 2400x3400 pages (65.28 MB) fit inside the 64 MiB
        // (67,108,864 B) working-set budget, but a third simultaneous page (~97.9 MB total)
        // exceeds the budget and MUST stay SampledSingle.
        val thirdPagePlan = headroomPlanner.plan(
            pageId = PageId(14L),
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2520,
            residentWorkingSetBytes = 2L * 2400L * 3400L * 4L,
        )
        assertTrue(
            thirdPagePlan is DecodePlan.SampledSingle,
            "third simultaneous 2400x3400 page must stay SampledSingle to protect 64 MiB working set, got $thirdPagePlan",
        )
        assertEquals(2, (thirdPagePlan as DecodePlan.SampledSingle).sampleSize)

        // Huge scan (4000x6000 = 24 MP > 9 MP) must NOT be promoted to full Single.
        val hugePlan = headroomPlanner.plan(
            pageId = PageId(12L),
            metadata = ImageSourceMetadata(size = IntSize(4000, 6000)),
            viewportWidth = 1080,
            viewportHeight = 2520,
        )
        assertTrue(hugePlan is DecodePlan.SampledSingle, "expected SampledSingle above 9 MP cap, got $hugePlan")
        assertEquals(2, (hugePlan as DecodePlan.SampledSingle).sampleSize)

        // Cropped 2400x3400 (2360x3360 content) with 20 MB resident tiles: input (32.64 MB) +
        // transient crop output (31.72 MB) + resident (20 MB) = 84.36 MB > 64 MiB -> stay SampledSingle.
        val cropped2400Geom = ImageSourceGeometry(
            encodedSize = IntSize(2400, 3400),
            contentRect = IntRect.fromLtwh(20, 20, 2360, 3360),
        )
        val croppedBudgetPlan = headroomPlanner.plan(
            pageId = PageId(15L),
            metadata = metadata,
            geometry = cropped2400Geom,
            viewportWidth = 1080,
            viewportHeight = 2520,
            residentWorkingSetBytes = 20_000_000L,
            extraDecodeTransientBytes = 2360L * 3360L * 4L,
        )
        assertTrue(
            croppedBudgetPlan is DecodePlan.SampledSingle,
            "cropped 2400x3400 with 20 MB resident must stay SampledSingle when transient crop copy exceeds budget, got $croppedBudgetPlan",
        )
        assertEquals(2, (croppedBudgetPlan as DecodePlan.SampledSingle).sampleSize)
        assertEquals(IntSize(1180, 1680), croppedBudgetPlan.targetSize)
    }

    @Test
    fun `no amount of RAM makes a page a bitmap that the canvas refuses to draw`() {
        val canvasLimitBytes = 100L * 1024L * 1024L
        val gib = 1024L * 1024L * 1024L

        fun plan(ramGib: Long, width: Int, height: Int, cameraScale: Float): DecodePlan {
            val budget = resolveReaderDecodeBudget(ReaderDownsamplingMode.LANCZOS3, ramGib * gib)
            return DecodePlanner(
                tilePolicy = TilePolicy(defaultWorkingSetCostBudgetBytes = budget.workingSetBudgetBytes),
                maxFullDecodePixels = budget.maxFullDecodePixels,
            ).plan(
                pageId = PageId(1L),
                metadata = ImageSourceMetadata(size = IntSize(width, height), mimeType = "image/jpeg"),
                viewportWidth = 1080,
                viewportHeight = 2400,
                cameraScale = cameraScale,
                capabilities = RendererCapabilities.Resolved(16384, 16384),
            )
        }

        for (ramGib in listOf(4L, 6L, 8L, 11L, 16L)) {
            for ((width, height) in listOf(4800 to 6400, 5000 to 7000, 6000 to 8000, 8192 to 8192)) {
                // Zoomed in, the page asks for full resolution by itself, without the promotion.
                for (cameraScale in listOf(1f, 2f, 5f)) {
                    val bytes = when (val plan = plan(ramGib, width, height, cameraScale)) {
                        is DecodePlan.Single -> plan.estimatedResidentCostBytes
                        is DecodePlan.SampledSingle -> plan.estimatedResidentCostBytes
                        else -> 0L
                    }
                    assertTrue(bytes <= canvasLimitBytes) {
                        "${width}x$height at $cameraScale with $ramGib GiB: $bytes bytes"
                    }
                }
            }
        }
        // The size this budget is meant for still skips the pre-decimation.
        assertTrue(plan(ramGib = 11L, width = 5732, height = 4075, cameraScale = 1f) is DecodePlan.Single)
    }

    @Test
    fun `allocator policy distinguishes CPU read, display-only and region tiles`() {
        assertEquals(
            DecodeAllocatorPolicy.SOFTWARE,
            DecodeAllocatorPolicy.resolve(PixelUsage.CPU_READ_REQUIRED, allowHardware = true),
        )
        assertEquals(
            DecodeAllocatorPolicy.SOFTWARE,
            DecodeAllocatorPolicy.resolve(PixelUsage.CPU_READ_REQUIRED, allowHardware = false),
        )
        assertEquals(
            DecodeAllocatorPolicy.HARDWARE,
            DecodeAllocatorPolicy.resolve(PixelUsage.DISPLAY_ONLY, allowHardware = true),
        )
        assertEquals(
            DecodeAllocatorPolicy.SOFTWARE,
            DecodeAllocatorPolicy.resolve(PixelUsage.DISPLAY_ONLY, allowHardware = false),
        )
        assertEquals(
            DecodeAllocatorPolicy.SOFTWARE,
            DecodeAllocatorPolicy.resolve(PixelUsage.REGION_TILE, allowHardware = true),
        )
    }

    @Test
    fun `planner carries the resolved allocator policy for display and CPU-read pages`() {
        val metadata = ImageSourceMetadata(size = IntSize(800, 1440), mimeType = "image/jpeg")
        val resolved = RendererCapabilities.Resolved(maxDrawableWidthPx = 8192, maxDrawableHeightPx = 8192)

        val displayPlan = planner.plan(
            pageId = PageId(16L),
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            pixelUsage = PixelUsage.DISPLAY_ONLY,
            capabilities = resolved,
        ) as DecodePlan.Single
        assertEquals(DecodeAllocatorPolicy.HARDWARE, displayPlan.allocatorPolicy)

        val cpuReadPlan = planner.plan(
            pageId = PageId(17L),
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            pixelUsage = PixelUsage.CPU_READ_REQUIRED,
            capabilities = resolved,
        ) as DecodePlan.Single
        assertEquals(DecodeAllocatorPolicy.SOFTWARE, cpuReadPlan.allocatorPolicy)

        val unknownCapabilitiesPlan = planner.plan(
            pageId = PageId(18L),
            metadata = metadata,
            viewportWidth = 1080,
            viewportHeight = 2400,
            pixelUsage = PixelUsage.DISPLAY_ONLY,
            capabilities = RendererCapabilities.Unknown,
        ) as DecodePlan.Single
        assertEquals(DecodeAllocatorPolicy.SOFTWARE, unknownCapabilitiesPlan.allocatorPolicy)
    }

    @Test
    fun `region tile usage forces tiling even when the page fits a single bitmap`() {
        val plan = planner.plan(
            pageId = PageId(19L),
            metadata = ImageSourceMetadata(size = IntSize(800, 1440)),
            viewportWidth = 1080,
            viewportHeight = 2400,
            pixelUsage = PixelUsage.REGION_TILE,
            capabilities = RendererCapabilities.Resolved(8192, 8192),
        )
        assertTrue(plan is DecodePlan.Tiled, "expected REGION_TILE to force Tiled, got $plan")
    }

    @Test
    fun `64 MiB single-bitmap budget splits 4096 square from one extra row at the same scale`() {
        val capabilities = RendererCapabilities.Resolved(16384, 16384)

        val exactBudgetPlan = planner.plan(
            pageId = PageId(20L),
            metadata = ImageSourceMetadata(size = IntSize(4096, 4096)),
            viewportWidth = 4096,
            viewportHeight = 4096,
            cameraScale = 1.0f,
            capabilities = capabilities,
            format = RasterFormat.ARGB_8888,
        )
        assertTrue(exactBudgetPlan is DecodePlan.Single, "expected 4096x4096 Single, got $exactBudgetPlan")
        assertEquals(
            TilePolicy.DEFAULT_WORKING_SET_COST_BUDGET_BYTES,
            exactBudgetPlan.estimatedResidentCostBytes,
        )

        val oneRowOverPlan = planner.plan(
            pageId = PageId(21L),
            metadata = ImageSourceMetadata(size = IntSize(4096, 4097)),
            viewportWidth = 4096,
            viewportHeight = 4097,
            cameraScale = 1.0f,
            capabilities = capabilities,
            format = RasterFormat.ARGB_8888,
        )
        assertTrue(oneRowOverPlan is DecodePlan.Tiled, "expected 4096x4097 Tiled, got $oneRowOverPlan")
        assertEquals(1, (oneRowOverPlan as DecodePlan.Tiled).lod.sampleSize)
    }

    @Test
    fun `8192 safety ceiling rejects one pixel beyond it at the same scale`() {
        val capabilities = RendererCapabilities.Resolved(16384, 16384)

        val withinCeiling = planner.plan(
            pageId = PageId(22L),
            metadata = ImageSourceMetadata(size = IntSize(8192, 1024)),
            viewportWidth = 8192,
            viewportHeight = 1024,
            cameraScale = 1.0f,
            capabilities = capabilities,
        )
        assertTrue(withinCeiling is DecodePlan.Single, "expected 8192x1024 Single, got $withinCeiling")
        assertEquals(
            IntSize(8192, 8192),
            capabilities.effectiveLimits(
                safetyLimitPx = TilePolicy.DEFAULT_SAFETY_DIMENSION_LIMIT_PX,
            ),
        )

        val beyondCeiling = planner.plan(
            pageId = PageId(23L),
            metadata = ImageSourceMetadata(size = IntSize(8193, 1024)),
            viewportWidth = 8193,
            viewportHeight = 1024,
            cameraScale = 1.0f,
            capabilities = capabilities,
        )
        assertTrue(beyondCeiling is DecodePlan.Tiled, "expected 8193x1024 Tiled, got $beyondCeiling")
        assertEquals(1, (beyondCeiling as DecodePlan.Tiled).lod.sampleSize)
    }
}
