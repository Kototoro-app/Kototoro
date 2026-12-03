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
        for (y in 0 until srcH) {
            val cy = cos(2.0 * PI * 0.39 * y)
            val rowOff = y * srcW
            for (x in 0 until srcW) {
                val v = (128.0 + 90.0 * cos(2.0 * PI * 0.43 * x) * cy).roundToInt().coerceIn(0, 255)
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
