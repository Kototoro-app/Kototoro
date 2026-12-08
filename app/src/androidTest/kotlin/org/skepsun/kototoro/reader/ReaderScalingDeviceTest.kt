package org.skepsun.kototoro.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.reader.image.ReaderScaledBitmapCache
import org.skepsun.kototoro.reader.image.ReaderScalingConfig
import org.skepsun.kototoro.reader.image.drawScaledReaderImage
import org.skepsun.kototoro.reader.image.resampleAndroidBitmap
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsCallbacks
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderOptionsState
import org.skepsun.kototoro.reader.ui.compose.ReaderDisplayOptionsPage
import org.skepsun.kototoro.reader.ui.compose.ReaderOptionsFeatures
import org.skepsun.kototoro.reader.ui.compose.rememberReaderOptionsStrings
import org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.ReaderResampleFilter
import org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class ReaderScalingDeviceTest {

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun agslAntiRingingBicubicEliminatesHaloAndStaysSharperThanBilinearOnDevice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        val srcW = 64
        val srcH = 32
        val dstW = 256
        val dstH = 128
        val stepBitmap = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(srcW * srcH) { idx ->
                val v = if ((idx % srcW) < 32) 32 else 224
                Color.rgb(v, v, v)
            }
            setPixels(pixels, 0, srcW, 0, 0, srcW, srcH)
        }
        val stepImage = stepBitmap.asImageBitmap()
        var currentConfig by mutableStateOf(
            ReaderScalingConfig(upsampling = ReaderUpsamplingMode.BILINEAR),
        )

        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val density = LocalDensity.current
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color.Black)
                                .semantics { testTagsAsResourceId = true },
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(
                                        width = with(density) { dstW.toDp() },
                                        height = with(density) { dstH.toDp() },
                                    )
                                    .testTag("scaling-step-canvas"),
                            ) {
                                drawScaledReaderImage(
                                    image = stepImage,
                                    dstOffset = IntOffset.Zero,
                                    dstSize = IntSize(dstW, dstH),
                                    colorFilter = null,
                                    scalingConfig = currentConfig,
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            val bounds = waitForNodeBounds("scaling-step-canvas")
            assertNotNull("Expected scaling-step-canvas bounds", bounds)
            val canvasRect = bounds!!

            val bilinearShot = instrumentation.uiAutomation.takeScreenshot()
            val bilinearRow = sampleCenterLumaRow(bilinearShot, canvasRect)
            bilinearShot.recycle()

            scenario.onActivity {
                currentConfig = ReaderScalingConfig(upsampling = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING)
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)

            val arShot = instrumentation.uiAutomation.takeScreenshot()
            val arRow = sampleCenterLumaRow(arShot, canvasRect)
            arShot.recycle()

            val arHalo = max(32.0 - arRow.min(), arRow.max() - 224.0)
            val bilinearWidth = edgeWidth10to90(bilinearRow)
            val arWidth = edgeWidth10to90(arRow)

            assertTrue(
                "AGSL anti-ringing bicubic must stay halo-free on GPU (got halo=$arHalo)",
                arHalo <= 1.5,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                assertTrue(
                    "GPU AGSL anti-ringing bicubic ($arWidth px) should stay sharper than bilinear ($bilinearWidth px)",
                    arWidth < bilinearWidth - 0.15,
                )
            }
        }
        stepBitmap.recycle()
    }

    @Test
    fun forcedCpuBicubicFallbackUsesPhysicalZoomTargetAndInterpolatesDiagonalAt1xAnd2x() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        val config = ReaderScalingConfig(upsampling = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING)

        fun createDiagonalBitmap(edge: Int): Bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(edge * edge) { idx ->
                val x = idx % edge
                val y = idx / edge
                if (x == y) Color.BLACK else Color.WHITE
            }
            setPixels(px, 0, edge, 0, 0, edge, edge)
        }

        val src300 = createDiagonalBitmap(300)
        val src600 = createDiagonalBitmap(600)
        val targetCanvasBitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        try {
            val drawScope = CanvasDrawScope()
            val composeCanvas = ComposeCanvas(targetCanvasBitmap.asImageBitmap())

            // 1x: 300x300 source into 600x600 layout at canvasScale = 1f -> physical target 600x600.
            val img300 = src300.asImageBitmap()
            val revBefore1x = cache.revision.value
            cache.beginDraw(1L)
            drawScope.draw(Density(1f), LayoutDirection.Ltr, composeCanvas, ComposeSize(600f, 600f)) {
                drawScaledReaderImage(
                    image = img300,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(600, 600),
                    colorFilter = null,
                    scalingConfig = config,
                    scaledCache = cache,
                    isInteracting = false,
                    canvasScale = 1f,
                    forceCpuBicubicFallback = true,
                )
            }
            withTimeout(10_000L) { cache.revision.first { it > revBefore1x } }
            val cached1x = cache.getOrSchedule(
                source = img300,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(300, 300),
                dstWidth = 600,
                dstHeight = 600,
                filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            )
            assertNotNull("Expected 600x600 CPU bicubic entry at 1x", cached1x)
            assertEquals(600, cached1x!!.width)
            assertEquals(600, cached1x.height)

            // 2x zoom: 600x600 source into 600x600 layout at canvasScale = 2f -> physical target 1200x1200 (NOT 600x600).
            val img600 = src600.asImageBitmap()
            val revBefore2x = cache.revision.value
            cache.beginDraw(2L)
            drawScope.draw(Density(1f), LayoutDirection.Ltr, composeCanvas, ComposeSize(600f, 600f)) {
                drawScaledReaderImage(
                    image = img600,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(600, 600),
                    colorFilter = null,
                    scalingConfig = config,
                    scaledCache = cache,
                    isInteracting = false,
                    canvasScale = 2f,
                    forceCpuBicubicFallback = true,
                )
            }
            withTimeout(10_000L) { cache.revision.first { it > revBefore2x } }
            val cached2x = cache.getOrSchedule(
                source = img600,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(600, 600),
                dstWidth = 1200,
                dstHeight = 1200,
                filter = ReaderResampleFilter.BICUBIC_ANTI_RINGING,
            )
            assertNotNull("Expected 1200x1200 CPU bicubic entry at 2x zoom", cached2x)
            assertEquals(1200, cached2x!!.width)
            assertEquals(1200, cached2x.height)

            // Verify interpolated intermediate grayscale pixels along the diagonal so nearest-neighbour cannot pass.
            val outBmp = cached2x.asAndroidBitmap()
            val rowPixels = IntArray(1200)
            var intermediateCount = 0
            for (y in 200 until 400) {
                outBmp.getPixels(rowPixels, 0, 1200, 0, y, 1200, 1)
                for (x in (y - 6).coerceAtLeast(0)..(y + 6).coerceAtMost(1199)) {
                    val v = Color.red(rowPixels[x])
                    if (v in 20..235) intermediateCount++
                }
            }
            assertTrue(
                "Expected interpolated diagonal gray pixels in 2x CPU bicubic output, got $intermediateCount",
                intermediateCount >= 200,
            )
        } finally {
            cache.clear()
            scope.cancel()
            src300.recycle()
            src600.recycle()
            targetCanvasBitmap.recycle()
        }
    }

    @Test
    fun lanczos3DownsamplingReducesFineScreentoneMoireMoreThanAreaOnDevice() = runBlocking {
        val srcW = 1725
        val srcH = 480
        val dstW = 1080
        val dstH = 300
        val tone = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(srcW * srcH)
        // Generate the fine screentone in physical linear light (encoded to sRGB) so the source
        // has constant physical mean luminance without an sRGB-gamma-squared low-frequency beat.
        for (y in 0 until srcH) {
            val cy = cos(2.0 * PI * 0.39 * y)
            val rowOff = y * srcW
            for (x in 0 until srcW) {
                val linear = (0.5 + 0.42 * cos(2.0 * PI * 0.43 * x) * cy).coerceIn(0.0, 1.0)
                val srgb = if (linear <= 0.0031308) {
                    linear * 12.92
                } else {
                    1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055
                }
                val v = (srgb * 255.0).roundToInt().coerceIn(0, 255)
                pixels[rowOff + x] = Color.rgb(v, v, v)
            }
        }
        tone.setPixels(pixels, 0, srcW, 0, 0, srcW, srcH)

        val areaBmp = resampleAndroidBitmap(
            bitmap = tone,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(srcW, srcH),
            dstWidth = dstW,
            dstHeight = dstH,
            filter = ReaderResampleFilter.AREA,
            parallel = true,
        )
        val lanczosBmp = resampleAndroidBitmap(
            bitmap = tone,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(srcW, srcH),
            dstWidth = dstW,
            dstHeight = dstH,
            filter = ReaderResampleFilter.LANCZOS3,
            parallel = true,
        )
        assertNotNull(areaBmp)
        assertNotNull(lanczosBmp)
        assertEquals(dstW, lanczosBmp!!.width)
        assertEquals(dstH, lanczosBmp.height)

        val areaStd = interiorLumaStd(areaBmp!!)
        val lanczosStd = interiorLumaStd(lanczosBmp)
        assertTrue(
            "Lanczos3 residual screentone std ($lanczosStd) should be far lower than Area ($areaStd)",
            lanczosStd < areaStd * 0.30,
        )
        assertTrue("Lanczos3 should suppress fine screentone near flat grey (got std=$lanczosStd)", lanczosStd < 4.5)

        areaBmp.recycle()
        lanczosBmp.recycle()
        tone.recycle()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun displayOptionsShowsImageScalingControlsAndUpdatesSelection() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        var selectedUp by mutableStateOf(ReaderUpsamplingMode.DEFAULT)
        var selectedDown by mutableStateOf(ReaderDownsamplingMode.DEFAULT)

        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val strings = rememberReaderOptionsStrings()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .semantics { testTagsAsResourceId = true },
                        ) {
                            ReaderDisplayOptionsPage(
                                state = ComposeReaderOptionsState(
                                    visible = true,
                                    upsamplingMode = selectedUp,
                                    downsamplingMode = selectedDown,
                                ),
                                callbacks = ComposeReaderOptionsCallbacks(
                                    onUpsamplingModeChanged = { selectedUp = it },
                                    onDownsamplingModeChanged = { selectedDown = it },
                                ),
                                strings = strings,
                                features = ReaderOptionsFeatures(
                                    chaptersReversed = true,
                                    imageScaling = true,
                                ),
                            )
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(300)

            // Scroll the Display options list slightly upward so the entire Image scaling card
            // (below Colour correction + Save) is comfortably within the viewport.
            val dm = instrumentation.targetContext.resources.displayMetrics
            instrumentation.uiAutomation.executeShellCommand(
                "input swipe ${dm.widthPixels / 2} ${(dm.heightPixels * 0.75f).roundToInt()} " +
                    "${dm.widthPixels / 2} ${(dm.heightPixels * 0.25f).roundToInt()} 250",
            ).close()
            SystemClock.sleep(400)

            assertNotNull("Image scaling group should render", waitForNodeBounds("reader-options-scaling-group"))
            val bicubicBounds = waitForTextBounds("Bicubic (AR)")
            assertNotNull("Bicubic (AR) chip should be visible", bicubicBounds)
            tapCenter(bicubicBounds!!)
            SystemClock.sleep(250)
            assertEquals(ReaderUpsamplingMode.BICUBIC_ANTI_RINGING, selectedUp)

            val ewaBounds = waitForTextBounds("EWA Robidoux")
            assertNotNull("EWA Robidoux chip should be visible", ewaBounds)
            tapCenter(ewaBounds!!)
            SystemClock.sleep(250)
            assertEquals(ReaderDownsamplingMode.EWA_ROBIDOUX, selectedDown)

            val lanczosBounds = waitForTextBounds("Lanczos3")
            assertNotNull("Lanczos3 chip should be visible", lanczosBounds)
            tapCenter(lanczosBounds!!)
            SystemClock.sleep(250)
            assertEquals(ReaderDownsamplingMode.LANCZOS3, selectedDown)
        }
    }

    @Test
    fun cacheStableIdentityReusesEntryAcrossFreshTileWrappers() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        val tile = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(90, 140, 200))
        }
        try {
            // First call with a fresh asImageBitmap() wrapper schedules exactly 1 job.
            assertNull(
                cache.getOrSchedule(
                    source = tile.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(400, 400),
                    dstWidth = 200,
                    dstHeight = 200,
                    filter = ReaderResampleFilter.LANCZOS3,
                ),
            )
            withTimeout(5_000L) {
                cache.revision.first { it >= 1L }
            }
            assertEquals(1L, cache.scheduledCount)
            assertEquals(1L, cache.completedCount)

            // Repeated redraws creating a brand-new AndroidImageBitmap wrapper each time must
            // hit the same cached entry and NEVER reschedule.
            repeat(6) {
                val hit = cache.getOrSchedule(
                    source = tile.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(400, 400),
                    dstWidth = 200,
                    dstHeight = 200,
                    filter = ReaderResampleFilter.LANCZOS3,
                )
                assertNotNull("Fresh asImageBitmap() wrapper over resident tile must hit cache", hit)
                assertEquals(200, hit!!.width)
            }
            assertEquals(1L, cache.scheduledCount)
            assertEquals(1L, cache.completedCount)
            assertEquals(6L, cache.cacheHitCount)
        } finally {
            cache.clear()
            scope.cancel()
            tile.recycle()
        }
    }

    @Test
    fun cacheBudgetRejectsOversizedEntryAndHoldsNineVisibleTilesWithoutThrashing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Small 1 MiB budget: 600x600x4 = 1.44 MB must be rejected BEFORE scheduling; 400x400x4 = 640 KB fits.
        val smallCache = ReaderScaledBitmapCache(scope = scope, maxCacheBytes = 1_000_000L, settleDebounceMs = 0L)
        val bigSrc = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val tiles = List(9) { idx ->
            Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(20 + idx * 20, 120, 200))
            }
        }
        val tileCache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        try {
            // Oversized target (> maxCacheBytes) must not schedule or bump revision.
            assertNull(
                smallCache.getOrSchedule(
                    source = bigSrc.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(800, 800),
                    dstWidth = 600,
                    dstHeight = 600,
                    filter = ReaderResampleFilter.LANCZOS3,
                ),
            )
            delay(150)
            assertEquals(0L, smallCache.scheduledCount)
            assertEquals(1L, smallCache.rejectedBudgetCount)
            assertEquals(0L, smallCache.revision.value)

            // In-budget target (400x400x4 = 640 KB <= 1 MB) succeeds and stays resident.
            assertNull(
                smallCache.getOrSchedule(
                    source = bigSrc.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(800, 800),
                    dstWidth = 400,
                    dstHeight = 400,
                    filter = ReaderResampleFilter.AREA,
                ),
            )
            withTimeout(5_000L) { smallCache.revision.first { it >= 1L } }
            assertEquals(1L, smallCache.completedCount)
            assertEquals(1, smallCache.cachedEntryCount)

            // Viewport with 9 visible tiles (> legacy 6-entry limit) must settle with 0 thrashing.
            for (t in tiles) {
                tileCache.getOrSchedule(
                    source = t.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(320, 320),
                    dstWidth = 200,
                    dstHeight = 200,
                    filter = ReaderResampleFilter.LANCZOS3,
                )
            }
            withTimeout(8_000L) { tileCache.revision.first { it >= 9L } }
            assertEquals(9L, tileCache.completedCount)
            assertEquals(9, tileCache.cachedEntryCount)

            // Redraw all 9 tiles with fresh wrappers: zero new jobs scheduled.
            for (t in tiles) {
                assertNotNull(
                    tileCache.getOrSchedule(
                        source = t.asImageBitmap(),
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(320, 320),
                        dstWidth = 200,
                        dstHeight = 200,
                        filter = ReaderResampleFilter.LANCZOS3,
                    ),
                )
            }
            assertEquals(9L, tileCache.scheduledCount)
            assertEquals(9L, tileCache.cacheHitCount)
        } finally {
            smallCache.clear()
            tileCache.clear()
            scope.cancel()
            bigSrc.recycle()
            tiles.forEach { it.recycle() }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26)
    fun cpuDownsamplingCanReadAHardwareDecodedPage() = runBlocking {
        val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.GREEN)
        val hardware = requireNotNull(source.copy(Bitmap.Config.HARDWARE, false))
        try {
            val result = requireNotNull(resampleAndroidBitmap(
                hardware, IntOffset.Zero, IntSize(64, 64), 32, 32, ReaderResampleFilter.AREA,
            ))
            try {
                assertEquals(Color.GREEN, result.getPixel(16, 16))
            } finally {
                result.recycle()
            }
        } finally {
            hardware.recycle()
            source.recycle()
        }
    }

    @Test
    fun stationaryTilesSettleAtEitherBudgetAndPanCanAdmitAnotherTile() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tiles = List(3) { Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888) }
        try {
            val tileBytes = 40L * 40 * 4
            for ((bytes, entries) in listOf(2 * tileBytes to 3, 3 * tileBytes to 2)) {
                val cache = ReaderScaledBitmapCache(scope, maxCacheBytes = bytes, maxCacheEntries = entries)
                try {
                    fun draw(indices: List<Int>) {
                        cache.beginDraw()
                        for (index in indices) {
                            cache.getOrSchedule(
                                tiles[index].asImageBitmap(), IntOffset.Zero, IntSize(80, 80),
                                40, 40, ReaderResampleFilter.AREA,
                            )
                        }
                    }
                    draw(listOf(0, 1, 2))
                    withTimeout(5_000L) { cache.revision.first { it == 2L } }
                    repeat(10) { draw(listOf(0, 1, 2)) }
                    assertEquals(2L, cache.scheduledCount)
                    assertEquals(2L, cache.completedCount)
                    assertEquals(2L, cache.revision.value)

                    draw(listOf(1, 2))
                    withTimeout(5_000L) { cache.revision.first { it == 3L } }
                    repeat(10) { draw(listOf(1, 2)) }
                    assertEquals(3L, cache.scheduledCount)
                    assertEquals(3L, cache.completedCount)
                    assertEquals(2, cache.cachedEntryCount)
                } finally {
                    cache.clear()
                }
            }
        } finally {
            scope.cancel()
            tiles.forEach { it.recycle() }
        }
    }

    @Test
    fun cacheCooperativeCancellationPreventsSupersededOrClearedPublish() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var hookCalls = 0
        val cache = ReaderScaledBitmapCache(
            scope = scope,
            settleDebounceMs = 0L,
            beforeResampleHook = {
                if (hookCalls++ == 0) {
                    firstEntered.complete(Unit)
                    releaseFirst.await()
                }
            },
        )
        val src = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        try {
            // Schedule job 1 (200x200) and wait until it is actively inside the semaphore permit.
            cache.getOrSchedule(src.asImageBitmap(), IntOffset.Zero, IntSize(400, 400), 200, 200, ReaderResampleFilter.LANCZOS3)
            withTimeout(3_000L) { firstEntered.await() }

            // A new zoom frame supersedes the previous size.
            cache.beginDraw()
            cache.getOrSchedule(src.asImageBitmap(), IntOffset.Zero, IntSize(400, 400), 220, 220, ReaderResampleFilter.LANCZOS3)
            releaseFirst.complete(Unit)

            withTimeout(5_000L) { cache.revision.first { it >= 1L } }
            delay(150)
            // Only job 2 (220x220) should reside in cache; superseded 200x200 must never publish.
            assertEquals(1L, cache.completedCount)
            assertEquals(1, cache.cachedEntryCount)
            assertNotNull(cache.getOrSchedule(src.asImageBitmap(), IntOffset.Zero, IntSize(400, 400), 220, 220, ReaderResampleFilter.LANCZOS3))

            // Now test clear() cancelling an in-flight job cleanly.
            val revBeforeClear = cache.revision.value
            val clearEntered = CompletableDeferred<Unit>()
            val releaseClear = CompletableDeferred<Unit>()
            val clearCache = ReaderScaledBitmapCache(
                scope = scope,
                settleDebounceMs = 0L,
                beforeResampleHook = {
                    clearEntered.complete(Unit)
                    releaseClear.await()
                },
            )
            clearCache.getOrSchedule(src.asImageBitmap(), IntOffset.Zero, IntSize(400, 400), 180, 180, ReaderResampleFilter.LANCZOS3)
            withTimeout(3_000L) { clearEntered.await() }
            clearCache.clear()
            releaseClear.complete(Unit)
            delay(200)
            assertEquals(0, clearCache.cachedEntryCount)
            assertEquals(0L, clearCache.revision.value)
            assertTrue(revBeforeClear >= 1L)
        } finally {
            cache.clear()
            scope.cancel()
            src.recycle()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun translucentEdgeDoesNotDarkenOnWhiteUnderGpuAgslOrCpuResampling() = runBlocking {
        // 2x1 opaque red + transparent black -> CPU AREA & LANCZOS3 must stay #80FF0000 (not #80800000).
        val edgeBmp = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, Color.argb(255, 255, 0, 0))
            setPixel(1, 0, Color.argb(0, 0, 0, 0))
        }
        val areaOut = resampleAndroidBitmap(edgeBmp, IntOffset.Zero, IntSize(2, 1), 1, 1, ReaderResampleFilter.AREA, parallel = false)!!
        val lanczosOut = resampleAndroidBitmap(edgeBmp, IntOffset.Zero, IntSize(2, 1), 1, 1, ReaderResampleFilter.LANCZOS3, parallel = false)!!
        for (out in listOf(areaOut, lanczosOut)) {
            val px = out.getPixel(0, 0)
            assertTrue("Alpha ~128 (got ${Color.alpha(px)})", Color.alpha(px) in 126..130)
            assertEquals("Red must remain 255 without dark fringe", 255, Color.red(px))
            assertEquals(0, Color.green(px))
            assertEquals(0, Color.blue(px))
        }
        areaOut.recycle()
        lanczosOut.recycle()
        edgeBmp.recycle()

        // Also render a 64x32 translucent red->transparent edge enlarged 4x on white via GPU AGSL Bicubic (AR)
        // and verify red stays >= 250 across the entire transition (zero dark fringe on white!).
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        val transStep = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(64 * 32) { idx ->
                if ((idx % 64) < 32) Color.argb(255, 255, 0, 0) else Color.argb(0, 0, 0, 0)
            }
            setPixels(pixels, 0, 64, 0, 0, 64, 32)
        }
        val transImg = transStep.asImageBitmap()
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val density = LocalDensity.current
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color.White)
                                .semantics { testTagsAsResourceId = true },
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(
                                        width = with(density) { 256.toDp() },
                                        height = with(density) { 128.toDp() },
                                    )
                                    .testTag("translucent-ar-canvas"),
                            ) {
                                drawScaledReaderImage(
                                    image = transImg,
                                    dstOffset = IntOffset.Zero,
                                    dstSize = IntSize(256, 128),
                                    colorFilter = null,
                                    scalingConfig = ReaderScalingConfig(upsampling = ReaderUpsamplingMode.BICUBIC_ANTI_RINGING),
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            val rect = waitForNodeBounds("translucent-ar-canvas")!!
            val shot = instrumentation.uiAutomation.takeScreenshot()
            val y = (rect.top + rect.bottom) / 2
            var minRed = 255
            for (x in (rect.left + 8) until (rect.right - 8)) {
                minRed = minOf(minRed, Color.red(shot.getPixel(x, y)))
            }
            shot.recycle()
            assertTrue("GPU AGSL Bicubic (AR) translucent red edge on white must not darken (minRed=$minRed)", minRed >= 248)
        }
        transStep.recycle()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuAgslDownsamplingMatchesCpuLinearLightParityAndZeroCpuJobs() = runBlocking {
        // 50% checkerboard (left half) + smooth gradient (right half) at 300x180 -> 200x120 (1.50x),
        // exercising live GPU shaders for AREA, EWA_ROBIDOUX, and LANCZOS3 with 0 CPU jobs.
        val srcW = 300
        val srcH = 180
        val dstW = 200
        val dstH = 120
        val srcBmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(srcW * srcH) { idx ->
                val x = idx % srcW
                val y = idx / srcW
                if (x < srcW / 2) {
                    if (((x + y) and 1) == 0) Color.WHITE else Color.BLACK
                } else {
                    val v = ((x - srcW / 2) * 255 / (srcW / 2)).coerceIn(0, 255)
                    Color.rgb(v, (v * 3 / 4), 255 - v)
                }
            }
            setPixels(px, 0, srcW, 0, 0, srcW, srcH)
        }
        val srcImg = srcBmp.asImageBitmap()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        var currentMode by mutableStateOf(ReaderDownsamplingMode.AREA)

        try {
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val density = LocalDensity.current
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color.Black)
                                    .semantics { testTagsAsResourceId = true },
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .size(
                                            width = with(density) { dstW.toDp() },
                                            height = with(density) { dstH.toDp() },
                                        )
                                        .testTag("gpu-downsample-parity-canvas"),
                                ) {
                                    drawScaledReaderImage(
                                        image = srcImg,
                                        dstOffset = IntOffset.Zero,
                                        dstSize = IntSize(dstW, dstH),
                                        colorFilter = null,
                                        scalingConfig = ReaderScalingConfig(downsampling = currentMode),
                                        scaledCache = cache,
                                    )
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(300)
                val rect = waitForNodeBounds("gpu-downsample-parity-canvas")!!

                val modes = listOf(
                    ReaderDownsamplingMode.AREA to ReaderResampleFilter.AREA,
                    ReaderDownsamplingMode.EWA_ROBIDOUX to ReaderResampleFilter.EWA_ROBIDOUX,
                    ReaderDownsamplingMode.LANCZOS3 to ReaderResampleFilter.LANCZOS3,
                )
                for ((mode, filter) in modes) {
                    scenario.onActivity { currentMode = mode }
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(300)

                    val shot = instrumentation.uiAutomation.takeScreenshot()
                    val cpuBmp = resampleAndroidBitmap(
                        srcBmp, IntOffset.Zero, IntSize(srcW, srcH), dstW, dstH, filter, parallel = false,
                    )!!
                    try {
                        // Verify checkerboard interior averages to Linear-Light ~187 (not sRGB 128).
                        // At exact 1.50x, alternating pixels cover 4/9 (~178) and 5/9 (~196), so
                        // average an interior 8x8 patch.
                        var checkerSum = 0.0
                        var checkerCnt = 0
                        val cx = rect.left + dstW / 4
                        val cy = rect.top + dstH / 2
                        for (dy in -4 until 4) {
                            for (dx in -4 until 4) {
                                checkerSum += Color.red(shot.getPixel(cx + dx, cy + dy))
                                checkerCnt++
                            }
                        }
                        val checkerLuma = checkerSum / checkerCnt
                        assertTrue(
                            "GPU $mode linear-light checkerboard expected ~187, got $checkerLuma",
                            checkerLuma in 180.0..195.0,
                        )

                        // Verify pixel parity between GPU and CPU over interior region (away from border).
                        var sumAbsDiff = 0.0
                        var count = 0
                        for (y in 12 until dstH - 12 step 4) {
                            for (x in 12 until dstW - 12 step 4) {
                                val gp = shot.getPixel(rect.left + x, rect.top + y)
                                val cp = cpuBmp.getPixel(x, y)
                                val dr = kotlin.math.abs(Color.red(gp) - Color.red(cp))
                                val dg = kotlin.math.abs(Color.green(gp) - Color.green(cp))
                                val db = kotlin.math.abs(Color.blue(gp) - Color.blue(cp))
                                sumAbsDiff += (dr + dg + db) / 3.0
                                count++
                            }
                        }
                        val mae = sumAbsDiff / count
                        assertTrue(
                            "GPU $mode vs CPU parity MAE should be <= 3.5 LSB (got $mae)",
                            mae <= 3.5,
                        )
                    } finally {
                        shot.recycle()
                        cpuBmp.recycle()
                    }
                }
                // GPU handled every draw: CPU cache must remain completely untouched.
                assertEquals("GPU downsampling must schedule 0 CPU jobs", 0L, cache.scheduledCount)
                assertEquals("GPU downsampling must keep 0 cached CPU bitmaps", 0, cache.cachedEntryCount)
            }
        } finally {
            cache.clear()
            scope.cancel()
            srcBmp.recycle()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuEwaRobidouxSuppresses45DegreeScreentoneBetterThanLanczos3AndDefaultOnDevice() {
        val srcW = 300
        val srcH = 200
        val dstW = 200
        val dstH = 133
        val diagFreq = 0.32
        val toneBmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(srcW * srcH) { idx ->
                val x = idx % srcW
                val y = idx / srcW
                val v = (128.0 + 96.0 * kotlin.math.sin(2.0 * PI * diagFreq * (x + y))).roundToInt().coerceIn(0, 255)
                Color.rgb(v, v, v)
            }
            setPixels(px, 0, srcW, 0, 0, srcW, srcH)
        }
        val toneImg = toneBmp.asImageBitmap()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        var currentMode by mutableStateOf(ReaderDownsamplingMode.DEFAULT)

        try {
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val density = LocalDensity.current
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color.Black)
                                    .semantics { testTagsAsResourceId = true },
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .size(
                                            width = with(density) { dstW.toDp() },
                                            height = with(density) { dstH.toDp() },
                                        )
                                        .testTag("gpu-ewa-screentone-canvas"),
                                ) {
                                    drawScaledReaderImage(
                                        image = toneImg,
                                        dstOffset = IntOffset.Zero,
                                        dstSize = IntSize(dstW, dstH),
                                        colorFilter = null,
                                        scalingConfig = ReaderScalingConfig(downsampling = currentMode),
                                    )
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(300)
                val rect = waitForNodeBounds("gpu-ewa-screentone-canvas")!!

                fun captureStd(mode: ReaderDownsamplingMode): Double {
                    scenario.onActivity { currentMode = mode }
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(300)
                    val shot = instrumentation.uiAutomation.takeScreenshot()
                    val crop = Bitmap.createBitmap(shot, rect.left, rect.top, dstW, dstH)
                    shot.recycle()
                    return try {
                        interiorLumaStd(crop)
                    } finally {
                        crop.recycle()
                    }
                }

                val defaultStd = captureStd(ReaderDownsamplingMode.DEFAULT)
                val lanczosStd = captureStd(ReaderDownsamplingMode.LANCZOS3)
                val ewaStd = captureStd(ReaderDownsamplingMode.EWA_ROBIDOUX)

                assertTrue(
                    "GPU EWA Robidoux (std=$ewaStd) must suppress 45-degree screentone better than " +
                        "GPU Lanczos3 (std=$lanczosStd) and Default (std=$defaultStd)",
                    ewaStd < lanczosStd * 0.65 && ewaStd < defaultStd * 0.5,
                )
            }
        } finally {
            toneBmp.recycle()
        }
    }

    @Test
    fun cacheServesExistingHitWhenScheduleOnMissIsFalseWithoutSchedulingNewJobs() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        val src = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 180, 220))
        }
        try {
            // Miss with scheduleOnMiss = false must NOT schedule anything.
            assertNull(
                cache.getOrSchedule(
                    source = src.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(400, 400),
                    dstWidth = 200,
                    dstHeight = 200,
                    filter = ReaderResampleFilter.EWA_ROBIDOUX,
                    scheduleOnMiss = false,
                ),
            )
            assertEquals(0L, cache.scheduledCount)

            // Populate cache with scheduleOnMiss = true.
            assertNull(
                cache.getOrSchedule(
                    source = src.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(400, 400),
                    dstWidth = 200,
                    dstHeight = 200,
                    filter = ReaderResampleFilter.EWA_ROBIDOUX,
                    scheduleOnMiss = true,
                ),
            )
            withTimeout(5_000L) { cache.revision.first { it >= 1L } }

            // Hit with scheduleOnMiss = false (simulating active swipe/drag) MUST serve cached bitmap.
            val hit = cache.getOrSchedule(
                source = src.asImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(400, 400),
                dstWidth = 200,
                dstHeight = 200,
                filter = ReaderResampleFilter.EWA_ROBIDOUX,
                scheduleOnMiss = false,
            )
            assertNotNull("Cache hit must be served during interaction (scheduleOnMiss = false)", hit)
            assertEquals(1L, cache.scheduledCount)
            assertEquals(1L, cache.cacheHitCount)
        } finally {
            cache.clear()
            scope.cancel()
            src.recycle()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuDownsamplingPreservesTranslucentPremultipliedEdgesInLinearLight() {
        val srcW = 256
        val srcH = 128
        val dstW = 128
        val dstH = 64
        val transStep = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val pixels = IntArray(srcW * srcH) { idx ->
                if ((idx % srcW) < srcW / 2) Color.argb(255, 255, 0, 0) else Color.argb(0, 0, 0, 0)
            }
            setPixels(pixels, 0, srcW, 0, 0, srcW, srcH)
        }
        val transImg = transStep.asImageBitmap()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        var currentMode by mutableStateOf(ReaderDownsamplingMode.AREA)

        try {
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val density = LocalDensity.current
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color.White)
                                    .semantics { testTagsAsResourceId = true },
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .size(
                                            width = with(density) { dstW.toDp() },
                                            height = with(density) { dstH.toDp() },
                                        )
                                        .testTag("translucent-downsample-canvas"),
                                ) {
                                    drawScaledReaderImage(
                                        image = transImg,
                                        dstOffset = IntOffset.Zero,
                                        dstSize = IntSize(dstW, dstH),
                                        colorFilter = null,
                                        scalingConfig = ReaderScalingConfig(downsampling = currentMode),
                                    )
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(300)
                val rect = waitForNodeBounds("translucent-downsample-canvas")!!

                for (mode in listOf(
                    ReaderDownsamplingMode.AREA,
                    ReaderDownsamplingMode.EWA_ROBIDOUX,
                    ReaderDownsamplingMode.LANCZOS3,
                )) {
                    scenario.onActivity { currentMode = mode }
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(300)
                    val shot = instrumentation.uiAutomation.takeScreenshot()
                    val y = (rect.top + rect.bottom) / 2
                    var minRed = 255
                    for (x in (rect.left + 8) until (rect.right - 8)) {
                        minRed = minOf(minRed, Color.red(shot.getPixel(x, y)))
                    }
                    shot.recycle()
                    assertTrue(
                        "GPU $mode translucent red edge on white must not darken (minRed=$minRed)",
                        minRed >= 245,
                    )
                }
            }
        } finally {
            transStep.recycle()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun heavyRatioDownsamplingUsesGpuAreaInterimThenSettlesToCpuExact() = runBlocking {
        // 3.0x reduction (600x300 -> 200x100) exceeds MAX_GPU_LANCZOS3_RATIO (1.5x) but is <= MAX_GPU_AREA_RATIO (4.0x).
        // While CPU Lanczos3 is gated, GPU Area interim must render Linear-Light ~188 on a 50% checkerboard;
        // once released, CPU Lanczos3 completes and populates the cache.
        val srcW = 600
        val srcH = 300
        val dstW = 200
        val dstH = 100
        val checkerBmp = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(srcW * srcH) { idx ->
                val x = idx % srcW
                val y = idx / srcW
                if (((x + y) and 1) == 0) Color.WHITE else Color.BLACK
            }
            setPixels(px, 0, srcW, 0, 0, srcW, srcH)
        }
        val checkerImg = checkerBmp.asImageBitmap()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cache = ReaderScaledBitmapCache(
            scope = scope,
            settleDebounceMs = 0L,
            beforeResampleHook = {
                entered.complete(Unit)
                release.await()
            },
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java).apply {
            putExtra("scene_recovery", true)
        }
        var drawTick by mutableStateOf(0)

        try {
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val density = LocalDensity.current
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color.Black)
                                    .semantics { testTagsAsResourceId = true },
                            ) {
                                Canvas(
                                    modifier = Modifier
                                        .size(
                                            width = with(density) { dstW.toDp() },
                                            height = with(density) { dstH.toDp() },
                                        )
                                        .testTag("heavy-ratio-interim-canvas"),
                                ) {
                                    @Suppress("UNUSED_EXPRESSION")
                                    drawTick
                                    drawScaledReaderImage(
                                        image = checkerImg,
                                        dstOffset = IntOffset.Zero,
                                        dstSize = IntSize(dstW, dstH),
                                        colorFilter = null,
                                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3),
                                        scaledCache = cache,
                                    )
                                }
                            }
                        }
                    }
                }
                withTimeout(5_000L) { entered.await() }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(300)
                val rect = waitForNodeBounds("heavy-ratio-interim-canvas")!!

                // Interim frame (while CPU Lanczos3 is blocked) must be GPU Area in Linear Light.
                // At 3.0x each 3x3 checkerboard block alternates 5/9 (~196) and 4/9 (~178), so an
                // interior 16x16 patch averages to ~187 (not sRGB ~128).
                val interimShot = instrumentation.uiAutomation.takeScreenshot()
                var sumLuma = 0.0
                var count = 0
                val cx = (rect.left + rect.right) / 2
                val cy = (rect.top + rect.bottom) / 2
                for (dy in -8 until 8) {
                    for (dx in -8 until 8) {
                        sumLuma += Color.red(interimShot.getPixel(cx + dx, cy + dy))
                        count++
                    }
                }
                val interimMean = sumLuma / count
                interimShot.recycle()
                assertTrue(
                    "Heavy-ratio GPU Area interim on 50% checkerboard expected Linear-Light ~187, got $interimMean",
                    interimMean in 182.0..192.0,
                )

                // Release CPU Lanczos3 job and verify it settles into cache cleanly.
                release.complete(Unit)
                withTimeout(8_000L) { cache.revision.first { it >= 1L } }
                assertEquals(1L, cache.completedCount)
                assertEquals(1, cache.cachedEntryCount)

                // Redraw and verify cache hit is served.
                scenario.onActivity { drawTick++ }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(200)
                assertTrue("Expected cache hit after CPU settle", cache.cacheHitCount >= 1L)
            }
        } finally {
            release.complete(Unit)
            cache.clear()
            scope.cancel()
            checkerBmp.recycle()
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun renderOnGpuToBitmap(
        width: Int,
        height: Int,
        colorSpace: android.graphics.ColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB),
        drawBlock: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
    ): Bitmap {
        val node = android.graphics.RenderNode("gpu-scaling-test")
        node.setPosition(0, 0, width, height)
        val canvas = node.beginRecording(width, height)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = ComposeCanvas(canvas),
            size = ComposeSize(width.toFloat(), height.toFloat()),
            block = drawBlock,
        )
        node.endRecording()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val buffer = android.hardware.HardwareBuffer.create(
                width,
                height,
                android.hardware.HardwareBuffer.RGBA_8888,
                1,
                android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or
                    android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
            )
            val renderer = android.graphics.HardwareBufferRenderer(buffer)
            try {
                renderer.setContentRoot(node)
                val latch = java.util.concurrent.CountDownLatch(1)
                var status = -1
                var fence: android.hardware.SyncFence? = null
                renderer.obtainRenderRequest()
                    .setColorSpace(colorSpace)
                    .draw({ it.run() }) { result ->
                        status = result.status
                        fence = result.fence
                        latch.countDown()
                    }
                assertTrue("HardwareBufferRenderer draw timed out", latch.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(
                    "HardwareBufferRenderer draw must succeed",
                    android.graphics.HardwareBufferRenderer.RenderResult.SUCCESS,
                    status,
                )
                fence?.awaitForever()
                fence?.close()
                // Wrap with SRGB so copy(ARGB_8888) reads the raw stored channel bytes without re-encoding.
                val wrapped = requireNotNull(
                    Bitmap.wrapHardwareBuffer(
                        buffer,
                        android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB),
                    ),
                )
                try {
                    return requireNotNull(wrapped.copy(Bitmap.Config.ARGB_8888, false))
                } finally {
                    wrapped.recycle()
                }
            } finally {
                renderer.close()
                buffer.close()
            }
        }

        val reader = android.media.ImageReader.Builder(width, height)
            .setMaxImages(2)
            .setDefaultHardwareBufferFormat(android.hardware.HardwareBuffer.RGBA_8888)
            .setUsage(
                android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or
                    android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                    android.hardware.HardwareBuffer.USAGE_CPU_READ_OFTEN,
            )
            .build()
        val renderer = android.graphics.HardwareRenderer()
        try {
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            val syncResult = renderer.createRenderRequest()
                .setWaitForPresent(true)
                .syncAndDraw()
            assertEquals("HardwareRenderer syncAndDraw must succeed", android.graphics.HardwareRenderer.SYNC_OK, syncResult)

            val image = requireNotNull(reader.acquireLatestImage()) { "Expected GPU rendered image" }
            try {
                val plane = image.planes[0]
                val rowStride = plane.rowStride
                val pixelStride = plane.pixelStride
                val buf = plane.buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val pixels = IntArray(width * height)
                for (y in 0 until height) {
                    val rowBase = y * rowStride
                    val dstRow = y * width
                    for (x in 0 until width) {
                        val off = rowBase + x * pixelStride
                        val r = bytes[off].toInt() and 0xFF
                        val g = bytes[off + 1].toInt() and 0xFF
                        val b = bytes[off + 2].toInt() and 0xFF
                        val a = bytes[off + 3].toInt() and 0xFF
                        pixels[dstRow + x] = Color.argb(a, r, g, b)
                    }
                }
                out.setPixels(pixels, 0, width, 0, 0, width, height)
                return out
            } finally {
                image.close()
            }
        } finally {
            renderer.destroy()
            reader.close()
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuShaderBindingsReleasePagesOnFilterSwitchAndCacheClear() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)

        fun drawTempPage(mode: ReaderDownsamplingMode): Pair<Long, java.lang.ref.WeakReference<Bitmap>> {
            var bmp: Bitmap? = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.DKGRAY)
            }
            val token = ReaderScaledBitmapCache.stableBitmapToken(bmp!!)
            val ref = java.lang.ref.WeakReference(bmp)
            val img = bmp.asImageBitmap()
            val out = renderOnGpuToBitmap(140, 140) {
                drawScaledReaderImage(
                    image = img,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(140, 140),
                    colorFilter = null,
                    scalingConfig = ReaderScalingConfig(downsampling = mode),
                    scaledCache = cache,
                )
            }
            out.recycle()
            bmp = null
            return token to ref
        }

        try {
            val (tokenA, refA) = drawTempPage(ReaderDownsamplingMode.AREA)
            val (tokenB, refB) = drawTempPage(ReaderDownsamplingMode.EWA_ROBIDOUX)
            val (tokenC, refC) = drawTempPage(ReaderDownsamplingMode.LANCZOS3)

            // 1) While cache is STILL ALIVE, switching filters must have released A and B so only
            //    the active filter (LANCZOS3) and page C remain bound.
            assertTrue("Expected active GPU shader binding while reader cache is open", cache.hasActiveGpuShaderBinding)
            assertEquals(org.skepsun.kototoro.reader.image.GpuShaderKind.LANCZOS3, cache.activeGpuShaderKind)
            assertEquals("Only latest page C may remain bound", tokenC, cache.activeGpuBitmapToken)
            assertTrue("Prior page A must not remain bound", cache.activeGpuBitmapToken != tokenA)
            assertTrue("Prior page B must not remain bound", cache.activeGpuBitmapToken != tokenB)

            repeat(5) {
                System.gc()
                System.runFinalization()
                SystemClock.sleep(50)
            }
            assertTrue("Page A should be eligible for collection after filter switch while cache stays open", refA.get() == null)
            assertTrue("Page B should be eligible for collection after filter switch while cache stays open", refB.get() == null)

            // 2) Closing the reader / returning to Default invokes cache.clear(), which must drop
            //    the remaining LANCZOS3 RuntimeShader and page C BitmapShader immediately.
            cache.clear()
            assertTrue("Expected GPU shader bindings cleared on cache.clear()", !cache.hasActiveGpuShaderBinding)
            assertEquals(-1L, cache.activeGpuBitmapToken)

            repeat(5) {
                System.gc()
                System.runFinalization()
                SystemClock.sleep(50)
            }
            assertTrue("Cleared GPU shader bindings must allow final page C to be collected", refC.get() == null)
        } finally {
            cache.clear()
            scope.cancel()
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuDownsamplingRespectsLinearColorSpaceTargetAndPreservesConstantInkAcrossAlphaEdge() {
        // 1) 50% checkerboard reduced 2:1 into BOTH an encoded sRGB GPU surface (~188) and a
        //    LINEAR_SRGB GPU surface (~128 = 0.5 linear, NOT ~188 = 0.735).
        val srcW = 64
        val srcH = 64
        val dstW = 32
        val dstH = 32
        val checker = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(srcW * srcH) { idx ->
                val x = idx % srcW
                val y = idx / srcW
                if (((x + y) and 1) == 0) Color.WHITE else Color.BLACK
            }
            setPixels(px, 0, srcW, 0, 0, srcW, srcH)
        }
        // 2) Constant neutral gray (#808080) with sharp alpha step (0 -> 255) under GPU Lanczos3:
        //    must NOT shift to #858585 when filtered alpha overshoots > 1.0.
        val alphaStepSrc = Bitmap.createBitmap(64, 16, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(64 * 16) { idx ->
                if ((idx % 64) < 32) Color.argb(255, 0x80, 0x80, 0x80) else 0x00000000
            }
            setPixels(px, 0, 64, 0, 0, 64, 16)
        }
        val cleanup = mutableListOf<Bitmap>(checker, alphaStepSrc)
        try {
            val checkerImg = checker.asImageBitmap()
            val srgbCs = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
            val linearCs = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.LINEAR_SRGB)

            val srgbTarget = renderOnGpuToBitmap(dstW, dstH, srgbCs) {
                drawScaledReaderImage(
                    image = checkerImg,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(dstW, dstH),
                    colorFilter = null,
                    scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.AREA),
                )
            }.also { cleanup += it }
            val srgbLuma = Color.red(srgbTarget.getPixel(dstW / 2, dstH / 2))
            assertTrue("Encoded sRGB GPU Area 50% checkerboard expected ~188, got $srgbLuma", srgbLuma in 182..193)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val linearTarget = renderOnGpuToBitmap(dstW, dstH, linearCs) {
                    drawScaledReaderImage(
                        image = checkerImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(dstW, dstH),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.AREA),
                    )
                }.also { cleanup += it }
                val linearLuma = Color.red(linearTarget.getPixel(dstW / 2, dstH / 2))
                assertTrue(
                    "LINEAR_SRGB GPU Area 50% checkerboard expected ~128 (0.5 linear, not 0.735), got $linearLuma",
                    linearLuma in 124..132,
                )

                // 3) Display-P3 wide-gamut target: saturated P3 red (1, 0, 0) and P3 green (0, 1, 0)
                //    have linear-sRGB components outside [0, 1]. Filtering MUST NOT clip them down
                //    to sRGB (~234, 51, 35) before converting back to Display-P3.
                val p3Cs = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3)
                fun createP3Bitmap(w: Int, h: Int, fillBytes: (x: Int, y: Int) -> ByteArray): Bitmap {
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, p3Cs)
                    val buf = java.nio.ByteBuffer.allocateDirect(w * h * 4)
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            buf.put(fillBytes(x, y))
                        }
                    }
                    buf.rewind()
                    bmp.copyPixelsFromBuffer(buf)
                    return bmp.also { cleanup += it }
                }
                val p3Red = createP3Bitmap(64, 64) { _, _ -> byteArrayOf(0xFF.toByte(), 0x00, 0x00, 0xFF.toByte()) }
                val p3Green = createP3Bitmap(64, 64) { _, _ -> byteArrayOf(0x00, 0xFF.toByte(), 0x00, 0xFF.toByte()) }
                val p3AlphaRed = createP3Bitmap(64, 16) { x, _ ->
                    if (x < 32) byteArrayOf(0xFF.toByte(), 0x00, 0x00, 0xFF.toByte()) else byteArrayOf(0, 0, 0, 0)
                }

                val p3DstW = 44
                val p3DstH = 44
                // Identity reference using Default draw onto Display-P3 HardwareBuffer.
                val p3RedRef = renderOnGpuToBitmap(p3DstW, p3DstH, p3Cs) {
                    drawScaledReaderImage(
                        image = p3Red.asImageBitmap(),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(p3DstW, p3DstH),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig.Default,
                    )
                }.also { cleanup += it }
                val refPx = p3RedRef.getPixel(p3DstW / 2, p3DstH / 2)
                assertTrue(
                    "Display-P3 identity reference should store saturated P3 red (R>=253, G<=2, B<=2), got (${Color.red(refPx)},${Color.green(refPx)},${Color.blue(refPx)})",
                    Color.red(refPx) >= 253 && Color.green(refPx) <= 2 && Color.blue(refPx) <= 2,
                )

                for (mode in listOf(ReaderDownsamplingMode.AREA, ReaderDownsamplingMode.EWA_ROBIDOUX, ReaderDownsamplingMode.LANCZOS3)) {
                    val outRed = renderOnGpuToBitmap(p3DstW, p3DstH, p3Cs) {
                        drawScaledReaderImage(
                            image = p3Red.asImageBitmap(),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(p3DstW, p3DstH),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = mode),
                        )
                    }.also { cleanup += it }
                    val rPx = outRed.getPixel(p3DstW / 2, p3DstH / 2)
                    assertTrue(
                        "Display-P3 $mode must preserve saturated P3 red without sRGB gamut clipping, got (${Color.red(rPx)},${Color.green(rPx)},${Color.blue(rPx)})",
                        Color.red(rPx) >= 252 && Color.green(rPx) <= 3 && Color.blue(rPx) <= 3,
                    )

                    val outGreen = renderOnGpuToBitmap(p3DstW, p3DstH, p3Cs) {
                        drawScaledReaderImage(
                            image = p3Green.asImageBitmap(),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(p3DstW, p3DstH),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = mode),
                        )
                    }.also { cleanup += it }
                    val gPx = outGreen.getPixel(p3DstW / 2, p3DstH / 2)
                    assertTrue(
                        "Display-P3 $mode must preserve saturated P3 green without sRGB gamut clipping, got (${Color.red(gPx)},${Color.green(gPx)},${Color.blue(gPx)})",
                        Color.red(gPx) <= 3 && Color.green(gPx) >= 252 && Color.blue(gPx) <= 3,
                    )
                }

                // Constant Display-P3 red across an alpha edge under live GPU Lanczos3 (1.45x) must preserve P3 red.
                val p3AlphaOut = renderOnGpuToBitmap(44, 11, p3Cs) {
                    drawScaledReaderImage(
                        image = p3AlphaRed.asImageBitmap(),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(44, 11),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3),
                    )
                }.also { cleanup += it }
                for (x in 0 until 44) {
                    val px = p3AlphaOut.getPixel(x, 5)
                    if (Color.alpha(px) >= 220) {
                        assertTrue(
                            "Display-P3 Lanczos3 alpha edge at x=$x clipped P3 red to (${Color.red(px)},${Color.green(px)},${Color.blue(px)})",
                            Color.red(px) >= 250 && Color.green(px) <= 4 && Color.blue(px) <= 4,
                        )
                    }
                }
            }

            val alphaStepDst = renderOnGpuToBitmap(44, 11, srgbCs) {
                drawScaledReaderImage(
                    image = alphaStepSrc.asImageBitmap(),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(44, 11),
                    colorFilter = null,
                    scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3),
                )
            }.also { cleanup += it }
            for (x in 0 until 44) {
                val px = alphaStepDst.getPixel(x, 5)
                val a = Color.alpha(px)
                if (a >= 200) {
                    val r = Color.red(px)
                    assertTrue(
                        "GPU Lanczos3 constant #808080 ink across alpha step shifted to $r at x=$x (a=$a)",
                        r in 0x7E..0x82,
                    )
                }
            }
        } finally {
            cleanup.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuPaddedTileMatchesUntiledWholeImageAcrossInternalSeam() {
        // Odd output width 300x200 -> 201x134 (1.49x, seam maps to x = 100.5 -> rounded to 101)
        // using actual tile-sized decoded buffers (left 158x200, right 158x200) with a vertical
        // black line at x = 150 and a diagonal crossing. Stitched GPU tiles must match the
        // whole-page GPU render on BOTH sides of the seam across AREA, EWA_ROBIDOUX, and LANCZOS3.
        val fullW = 300
        val fullH = 200
        val dstW = 201
        val dstH = 134
        val seamX = 150
        val pad = 8
        val fullBmp = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888).apply {
            val px = IntArray(fullW * fullH) { idx ->
                val x = idx % fullW
                val y = idx / fullW
                if (x == seamX || kotlin.math.abs((x - 100) - y) <= 1) Color.BLACK else Color.WHITE
            }
            setPixels(px, 0, fullW, 0, 0, fullW, fullH)
        }
        val leftTileBmp = Bitmap.createBitmap(fullBmp, 0, 0, seamX + pad, fullH)
        val rightTileBmp = Bitmap.createBitmap(fullBmp, seamX - pad, 0, (fullW - seamX) + pad, fullH)
        val cleanup = mutableListOf<Bitmap>(fullBmp, leftTileBmp, rightTileBmp)

        val grid = org.skepsun.kototoro.reader.image.TileGrid(
            pageId = org.skepsun.kototoro.reader.core.PageId(77L),
            geometry = org.skepsun.kototoro.reader.core.ImageSourceGeometry(
                encodedSize = org.skepsun.kototoro.reader.core.IntSize(fullW, fullH),
            ),
            split = org.skepsun.kototoro.reader.image.TileSplit.NONE,
            tileDimension = org.skepsun.kototoro.reader.core.IntSize(seamX, fullH),
            sampleSize = 1,
            seamPaddingPx = pad,
        )
        val leftSpec = grid.allTiles().first { it.logicalRect.left == 0 }
        val rightSpec = grid.allTiles().first { it.logicalRect.left == seamX }
        val leftParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = grid,
            spec = leftSpec,
            tileBitmapWidth = leftTileBmp.width,
            tileBitmapHeight = leftTileBmp.height,
            splitOriginX = 0,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = dstW.toFloat() / fullW.toFloat(),
            toScreenY = dstH.toFloat() / fullH.toFloat(),
        )!!
        val rightParams = org.skepsun.kototoro.reader.render.compose.TiledPageDrawMath.computeTileDrawParams(
            grid = grid,
            spec = rightSpec,
            tileBitmapWidth = rightTileBmp.width,
            tileBitmapHeight = rightTileBmp.height,
            splitOriginX = 0,
            screenLeft = 0f,
            screenTop = 0f,
            toScreenX = dstW.toFloat() / fullW.toFloat(),
            toScreenY = dstH.toFloat() / fullH.toFloat(),
        )!!

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sharedCache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        try {
            val fullImg = fullBmp.asImageBitmap()
            val leftImg = leftTileBmp.asImageBitmap()
            val rightImg = rightTileBmp.asImageBitmap()
            for (mode in listOf(ReaderDownsamplingMode.AREA, ReaderDownsamplingMode.EWA_ROBIDOUX, ReaderDownsamplingMode.LANCZOS3)) {
                val wholeOut = renderOnGpuToBitmap(dstW, dstH) {
                    drawScaledReaderImage(
                        image = fullImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(dstW, dstH),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = mode),
                    )
                }.also { cleanup += it }

                sharedCache.beginDraw()
                val stitchedOut = renderOnGpuToBitmap(dstW, dstH) {
                    drawScaledReaderImage(
                        image = leftImg,
                        srcOffset = leftParams.srcOffset,
                        srcSize = leftParams.srcSize,
                        sampleOffset = leftParams.sampleOffset,
                        sampleSize = leftParams.sampleSize,
                        srcOriginX = leftParams.srcOriginX,
                        srcOriginY = leftParams.srcOriginY,
                        srcSpanWidth = leftParams.srcSpanWidth,
                        srcSpanHeight = leftParams.srcSpanHeight,
                        dstOffset = leftParams.dstOffset,
                        dstSize = leftParams.dstSize,
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = mode),
                        scaledCache = sharedCache,
                    )
                    drawScaledReaderImage(
                        image = rightImg,
                        srcOffset = rightParams.srcOffset,
                        srcSize = rightParams.srcSize,
                        sampleOffset = rightParams.sampleOffset,
                        sampleSize = rightParams.sampleSize,
                        srcOriginX = rightParams.srcOriginX,
                        srcOriginY = rightParams.srcOriginY,
                        srcSpanWidth = rightParams.srcSpanWidth,
                        srcSpanHeight = rightParams.srcSpanHeight,
                        dstOffset = rightParams.dstOffset,
                        dstSize = rightParams.dstSize,
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = mode),
                        scaledCache = sharedCache,
                    )
                }.also { cleanup += it }

                var maxDiff = 0
                for (y in 0 until dstH) {
                    for (x in 0 until dstW) {
                        val diff = kotlin.math.abs(
                            Color.red(wholeOut.getPixel(x, y)) - Color.red(stitchedOut.getPixel(x, y)),
                        )
                        if (diff > maxDiff) maxDiff = diff
                    }
                }
                assertTrue(
                    "GPU $mode odd-width (300->201) stitched tiles diverged from whole image by $maxDiff LSB",
                    maxDiff <= 2,
                )
            }
        } finally {
            sharedCache.clear()
            scope.cancel()
            cleanup.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuSharedCacheReusesSpreadShadersAvoidsSeamCracksAndHandlesHardwareBitmaps() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 0L)
        val cleanup = mutableListOf<Bitmap>()
        try {
            // 1) Abutting solid-white tiles over a PURE BLACK background under fractional translate
            //    and scale must NOT bleed black through the internal tile seam (no Paint AA crack).
            val whiteTileA = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }.also { cleanup += it }
            val whiteTileB = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }.also { cleanup += it }
            val imgA = whiteTileA.asImageBitmap()
            val imgB = whiteTileB.asImageBitmap()

            for (mode in listOf(ReaderDownsamplingMode.AREA, ReaderDownsamplingMode.EWA_ROBIDOUX)) {
                cache.beginDraw()
                val out = renderOnGpuToBitmap(260, 160) {
                    drawRect(color = androidx.compose.ui.graphics.Color.Black)
                    withTransform({
                        translate(left = 10.37f, top = 8.29f)
                        scale(scaleX = 1.37f, scaleY = 1.37f, pivot = androidx.compose.ui.geometry.Offset.Zero)
                    }) {
                        drawScaledReaderImage(
                            image = imgA,
                            dstOffset = IntOffset(0, 0),
                            dstSize = IntSize(80, 60),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = mode),
                            scaledCache = cache,
                            canvasScale = 1.37f,
                        )
                        drawScaledReaderImage(
                            image = imgB,
                            dstOffset = IntOffset(80, 0),
                            dstSize = IntSize(80, 60),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = mode),
                            scaledCache = cache,
                            canvasScale = 1.37f,
                        )
                    }
                }.also { cleanup += it }
                // Interior region spans x in [20..210], y in [20..80] and crosses the fractional
                // internal seam at x = 10.37 + 80 * 1.37 = 119.97.
                var minLuma = 255
                for (y in 20 until 80) {
                    for (x in 20 until 210) {
                        minLuma = minOf(minLuma, Color.red(out.getPixel(x, y)))
                    }
                }
                assertTrue(
                    "GPU $mode abutting tiles under fractional zoom/pan bled background at seam (minLuma=$minLuma)",
                    minLuma >= 254,
                )
            }

            // 2) Frame-scoped BitmapShader reuse: a 2-page spread reuses both BitmapShaders with
            //    ZERO allocations on steady-state frames, and sweeps turned-away pages on the next frame.
            cache.clear()
            fun drawSpreadAndReturnRefs(): Pair<java.lang.ref.WeakReference<Bitmap>, java.lang.ref.WeakReference<Bitmap>> {
                val pageA = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.LTGRAY) }
                val pageB = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
                val imgA = pageA.asImageBitmap()
                val imgB = pageB.asImageBitmap()
                fun drawFrame() {
                    cache.beginDraw()
                    renderOnGpuToBitmap(128, 64) {
                        drawScaledReaderImage(
                            image = imgA,
                            dstOffset = IntOffset(0, 0),
                            dstSize = IntSize(64, 64),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.EWA_ROBIDOUX),
                            scaledCache = cache,
                        )
                        drawScaledReaderImage(
                            image = imgB,
                            dstOffset = IntOffset(64, 0),
                            dstSize = IntSize(64, 64),
                            colorFilter = null,
                            scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.EWA_ROBIDOUX),
                            scaledCache = cache,
                        )
                    }.recycle()
                }
                drawFrame()
                assertEquals("Frame 1 of 2-page spread should allocate 2 BitmapShaders", 2L, cache.gpuBitmapShaderAllocationCount)
                drawFrame()
                drawFrame()
                assertEquals("Steady-state spread frames must reuse BitmapShaders with 0 new allocations", 2L, cache.gpuBitmapShaderAllocationCount)
                return java.lang.ref.WeakReference(pageA) to java.lang.ref.WeakReference(pageB)
            }
            val (refA, refB) = drawSpreadAndReturnRefs()

            // Turn to a new page C while keeping the same EWA filter: after 2 frames, A and B must be swept.
            val pageC = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.GRAY)
            }.also { cleanup += it }
            val imgC = pageC.asImageBitmap()
            repeat(2) {
                cache.beginDraw()
                renderOnGpuToBitmap(64, 64) {
                    drawScaledReaderImage(
                        image = imgC,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(64, 64),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.EWA_ROBIDOUX),
                        scaledCache = cache,
                    )
                }.recycle()
            }
            assertEquals("Turning to page C should allocate 1 new BitmapShader and reuse it on next frame", 3L, cache.gpuBitmapShaderAllocationCount)
            repeat(5) {
                System.gc()
                System.runFinalization()
                SystemClock.sleep(50)
            }
            assertTrue("Turned-away spread page A should be swept and collectible", refA.get() == null)
            assertTrue("Turned-away spread page B should be swept and collectible", refB.get() == null)

            // 3) Bitmap.Config.HARDWARE zero-copy source through live GPU AREA / EWA / LANCZOS3 (1.45x).
            val checkerSw = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                val px = IntArray(64 * 64) { idx ->
                    if ((((idx % 64) + (idx / 64)) and 1) == 0) Color.WHITE else Color.BLACK
                }
                setPixels(px, 0, 64, 0, 0, 64, 64)
            }.also { cleanup += it }
            val checkerHw = requireNotNull(checkerSw.copy(Bitmap.Config.HARDWARE, false)).also { cleanup += it }
            val checkerHwImg = checkerHw.asImageBitmap()
            for (mode in listOf(ReaderDownsamplingMode.AREA, ReaderDownsamplingMode.EWA_ROBIDOUX, ReaderDownsamplingMode.LANCZOS3)) {
                cache.beginDraw()
                val out = renderOnGpuToBitmap(44, 44) {
                    drawScaledReaderImage(
                        image = checkerHwImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(44, 44),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = mode),
                        scaledCache = cache,
                    )
                }.also { cleanup += it }
                var sum = 0.0
                var cnt = 0
                for (y in 18 until 26) {
                    for (x in 18 until 26) {
                        sum += Color.red(out.getPixel(x, y))
                        cnt++
                    }
                }
                val meanLuma = sum / cnt
                assertTrue(
                    "GPU $mode on Bitmap.Config.HARDWARE 50% checkerboard expected Linear-Light ~188, got $meanLuma",
                    meanLuma in 182.0..193.0,
                )
            }
        } finally {
            cache.clear()
            scope.cancel()
            cleanup.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun gpuMixedSpreadReusesPerKindShadersAndReleasesAfterShaderFreeFrames() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Long settle debounce keeps the >1.5x page on its live GPU AREA interim path across
        // repeated frames so we verify both RuntimeShaders stay warm together without thrashing.
        val cache = ReaderScaledBitmapCache(scope = scope, settleDebounceMs = 60_000L)
        val cleanup = mutableListOf<Bitmap>()
        try {
            // 1) Mixed-resolution spread under Lanczos3: left page at 1.4x (GPU LANCZOS3) and right
            //    page at 1.8x (GPU AREA interim while CPU Lanczos3 is not yet scheduled/cached).
            //    Repeated redraws must reuse BOTH RuntimeShaders and BOTH BitmapShaders with 0 churn.
            val pageLeft = Bitmap.createBitmap(140, 140, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.LTGRAY)
            }.also { cleanup += it }
            val pageRight = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.DKGRAY)
            }.also { cleanup += it }
            val imgLeft = pageLeft.asImageBitmap()
            val imgRight = pageRight.asImageBitmap()

            fun drawMixedSpreadFrame() {
                cache.beginDraw()
                renderOnGpuToBitmap(200, 100) {
                    drawScaledReaderImage(
                        image = imgLeft,
                        dstOffset = IntOffset(0, 0),
                        dstSize = IntSize(100, 100), // 1.4x -> live GPU LANCZOS3
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3),
                        scaledCache = cache,
                    )
                    drawScaledReaderImage(
                        image = imgRight,
                        dstOffset = IntOffset(100, 0),
                        dstSize = IntSize(100, 100), // 1.8x > 1.5x -> live GPU AREA interim
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.LANCZOS3),
                        scaledCache = cache,
                    )
                }.recycle()
            }

            drawMixedSpreadFrame()
            assertEquals(
                "Mixed spread frame 1 should compile 2 RuntimeShaders (LANCZOS3 + AREA)",
                2L,
                cache.gpuRuntimeShaderAllocationCount,
            )
            assertEquals(
                "Mixed spread frame 1 should allocate 2 BitmapShaders",
                2L,
                cache.gpuBitmapShaderAllocationCount,
            )
            drawMixedSpreadFrame()
            drawMixedSpreadFrame()
            assertEquals(
                "Steady-state mixed spread frames must NOT recompile RuntimeShaders",
                2L,
                cache.gpuRuntimeShaderAllocationCount,
            )
            assertEquals(
                "Steady-state mixed spread frames must NOT reallocate BitmapShaders",
                2L,
                cache.gpuBitmapShaderAllocationCount,
            )

            // 2) Shader-free frames with the same cache still alive must drop RuntimeShader +
            //    BitmapShader references so the previously filtered page is GC-collectible.
            cache.clear()
            fun drawFilteredPageAndReturnRef(): java.lang.ref.WeakReference<Bitmap> {
                val filteredPage = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.GRAY)
                }
                val filteredImg = filteredPage.asImageBitmap()
                cache.beginDraw()
                renderOnGpuToBitmap(64, 64) {
                    drawScaledReaderImage(
                        image = filteredImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(64, 64),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.EWA_ROBIDOUX),
                        scaledCache = cache,
                    )
                }.recycle()
                assertTrue("Filtered frame should bind GPU shader", cache.hasActiveGpuShaderBinding)
                return java.lang.ref.WeakReference(filteredPage)
            }
            val oldPageRef = drawFilteredPageAndReturnRef()

            val smallPage = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }.also { cleanup += it }
            val smallImg = smallPage.asImageBitmap()
            // Draw two shader-free frames (1:1 identity draw) WITHOUT calling cache.clear().
            repeat(2) {
                cache.beginDraw()
                renderOnGpuToBitmap(64, 64) {
                    drawScaledReaderImage(
                        image = smallImg,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(64, 64),
                        colorFilter = null,
                        scalingConfig = ReaderScalingConfig(downsampling = ReaderDownsamplingMode.EWA_ROBIDOUX),
                        scaledCache = cache,
                    )
                }.recycle()
            }
            assertTrue(
                "Shader-free frames must release stale GPU shader bindings without waiting for cache.clear()",
                !cache.hasActiveGpuShaderBinding,
            )
            assertEquals(-1L, cache.activeGpuBitmapToken)
            repeat(5) {
                System.gc()
                System.runFinalization()
                SystemClock.sleep(50)
            }
            assertTrue(
                "Previously filtered page must be GC-collectible after shader-free frames",
                oldPageRef.get() == null,
            )
        } finally {
            cache.clear()
            scope.cancel()
            cleanup.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun sampleCenterLumaRow(screenshot: Bitmap, rect: Rect): DoubleArray {
        val y = ((rect.top + rect.bottom) / 2).coerceIn(0, screenshot.height - 1)
        val left = (rect.left + 8).coerceIn(0, screenshot.width - 1)
        val right = (rect.right - 8).coerceIn(left + 1, screenshot.width)
        return DoubleArray(right - left) { i ->
            val c = screenshot.getPixel(left + i, y)
            0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
        }
    }

    private fun edgeWidth10to90(row: DoubleArray): Double {
        fun crossing(fraction: Double): Double {
            val target = 32.0 + 192.0 * fraction
            for (i in 0 until row.size - 1) {
                if (row[i] <= target && target < row[i + 1]) {
                    return i + (target - row[i]) / (row[i + 1] - row[i])
                }
            }
            error("Did not find $fraction crossing in sampled GPU row")
        }
        return crossing(0.9) - crossing(0.1)
    }

    private fun interiorLumaStd(bmp: Bitmap): Double {
        val pad = 20
        val w = bmp.width - 2 * pad
        val h = bmp.height - 2 * pad
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, pad, pad, w, h)
        var sum = 0.0
        for (p in pixels) {
            sum += Color.red(p)
        }
        val mean = sum / pixels.size
        var sq = 0.0
        for (p in pixels) {
            val d = Color.red(p) - mean
            sq += d * d
        }
        return sqrt(sq / pixels.size)
    }

    private fun waitForNodeBounds(tag: String, timeoutMs: Long = 5_000L): Rect? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        while (SystemClock.uptimeMillis() < deadline) {
            val root = uiAutomation.rootInActiveWindow
            if (root != null) {
                val found = findNodeByResourceId(root, tag)
                if (found != null) {
                    val rect = Rect()
                    found.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) return rect
                }
            }
            SystemClock.sleep(100)
        }
        return null
    }

    private fun waitForTextBounds(text: String, timeoutMs: Long = 5_000L): Rect? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        while (SystemClock.uptimeMillis() < deadline) {
            val root = uiAutomation.rootInActiveWindow
            if (root != null) {
                val found = findNodeByText(root, text)
                if (found != null) {
                    val rect = Rect()
                    found.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) return rect
                }
            }
            SystemClock.sleep(100)
        }
        return null
    }

    private fun findNodeByText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val hit = findNodeByText(child, text)
            if (hit != null) return hit
        }
        return null
    }

    private fun findNodeByResourceId(node: AccessibilityNodeInfo, tag: String): AccessibilityNodeInfo? {
        val resName = node.viewIdResourceName
        if (resName == tag || resName?.endsWith("/$tag") == true) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val hit = findNodeByResourceId(child, tag)
            if (hit != null) return hit
        }
        return null
    }

    private fun tapCenter(rect: Rect) {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        uiAutomation.executeShellCommand("input tap ${rect.centerX()} ${rect.centerY()}").close()
    }
}
