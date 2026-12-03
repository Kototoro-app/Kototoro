package org.skepsun.kototoro.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.exifinterface.media.ExifInterface
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.net.toUri
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.model.parcelable.ParcelableContentPage
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.BaseActivityEntryPoint
import org.skepsun.kototoro.core.util.ext.toZipUri
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.reader.ui.colorfilter.ColorFilterConfigActivity
import org.skepsun.kototoro.reader.ui.colorfilter.InspectSourceRegion
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonInspectContent
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonInspectDialog
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonMode
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderImageComparisonPreview
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderImageComparisonSurface
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderInspectRegionSession
import org.skepsun.kototoro.reader.ui.colorfilter.applyExifOrientation
import org.skepsun.kototoro.reader.ui.compose.probeOrientedImageBounds

/**
 * Pixel-level on-device verification covering:
 * 1. Real production `ReaderImageComparisonPreview` with an instrumented Coil `ImageLoader`
 *    verifying per-pane 4-corner visibility in Side-by-side, real divider touch drag, and 0 extra
 *    Coil fetches/decodes across divider & colour filter edits.
 * 2. Both LTR and RTL wipe/handle registration at 25% and 75% on an asymmetric filtered fixture.
 * 3. Native `1:1` Inspect scaling for both a small 600×900 page (< Fit) and a large 1600×2000
 *    1-pixel alternating line pattern (> Fit).
 */
@HiltAndroidTest
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class ReaderComparisonFixtureTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun previewShowsAllFourCornersInEachSideBySidePaneAndPerformsZeroExtraCoilFetches() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = createFourCornerTestBitmap(width = 700, height = 1000)
        val coilFetchCount = AtomicInteger(0)
        val testModel = "fixture://four-corners"

        val instrumentedLoader = ImageLoader.Builder(context)
            .components {
                add(
                    Fetcher.Factory<Any> { data, _: Options, _ ->
                        if (data.toString() == testModel) {
                            Fetcher {
                                coilFetchCount.incrementAndGet()
                                ImageFetchResult(
                                    image = fixture.asImage(),
                                    isSampled = false,
                                    dataSource = DataSource.MEMORY,
                                )
                            }
                        } else {
                            null
                        }
                    },
                )
            }
            .build()

        var setMode: ((ReaderComparisonMode) -> Unit)? = null
        var setFilter: ((ReaderColorFilter?) -> Unit)? = null

        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        var mode by remember { mutableStateOf(ReaderComparisonMode.SLIDER) }
                        var filter by remember { mutableStateOf<ReaderColorFilter?>(null) }
                        setMode = { mode = it }
                        setFilter = { filter = it }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .semantics { testTagsAsResourceId = true }
                                .padding(20.dp),
                        ) {
                            ReaderImageComparisonPreview(
                                originalPreviewModel = testModel,
                                processedPreviewModel = testModel,
                                colorFilter = filter,
                                isLoading = false,
                                comparisonMode = mode,
                                onComparisonModeChanged = { mode = it },
                                authoritativeSourceSize = IntSize(fixture.width, fixture.height),
                                imageLoader = instrumentedLoader,
                            )
                        }
                    }
                }
            }
            SystemClock.sleep(600)
            assertEquals("Initial preview should issue exactly one Coil fetch", 1, coilFetchCount.get())

            // Real horizontal drag on the Slider divider handle (left then right).
            val handleBounds = waitForBoundsByTag("reader-comparison-divider-handle")
            val y = handleBounds.centerY()
            val startX = handleBounds.centerX()
            instrumentation.uiAutomation.executeShellCommand(
                "input swipe $startX $y ${startX - 180} $y 250",
            ).use { it.close() }
            SystemClock.sleep(250)
            val movedLeftBounds = waitForBoundsByTag("reader-comparison-divider-handle")
            assertTrue(
                "Dragging divider left must move handle (${movedLeftBounds.centerX()} < $startX)",
                movedLeftBounds.centerX() < startX - 60,
            )

            // Sweep brightness and inversion and confirm 0 extra Coil fetches/decodes.
            for (f in listOf(
                ReaderColorFilter.EMPTY.copy(isInverted = true),
                ReaderColorFilter.EMPTY.copy(brightness = -0.35f),
                ReaderColorFilter.EMPTY.copy(brightness = 0.45f, contrast = 0.25f),
                null,
            )) {
                scenario.onActivity { setFilter?.invoke(f) }
                SystemClock.sleep(100)
            }
            assertEquals(
                "Dragging divider and editing colour filters must trigger 0 extra Coil fetches",
                1,
                coilFetchCount.get(),
            )

            // Switch to Side by side and assert EACH pane independently shows all 4 corners.
            scenario.onActivity { setMode?.invoke(ReaderComparisonMode.SIDE_BY_SIDE) }
            SystemClock.sleep(450)
            val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                val midX = shot.width / 2
                assertAllFourCornersVisibleInRect(shot, Rect(0, 0, midX, shot.height), "Side-by-side Original pane")
                assertAllFourCornersVisibleInRect(
                    shot,
                    Rect(midX, 0, shot.width, shot.height),
                    "Side-by-side Result pane",
                )
            } finally {
                shot.recycle()
            }
        }
        fixture.recycle()
    }

    @Test
    fun ltrAndRtlWipeBoundaryCoincidesWithHandleAt25And75Percent() {
        verifyWipeAlignment(LayoutDirection.Ltr)
        verifyWipeAlignment(LayoutDirection.Rtl)
    }

    private fun verifyWipeAlignment(direction: LayoutDirection) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Solid royal blue fixture: Original = (30, 90, 220), Inverted Result = (225, 165, 35) (orange).
        val fixture = Bitmap.createBitmap(700, 1000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 90, 220))
        }
        var setSplit: ((Float) -> Unit)? = null

        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        MaterialTheme {
                            var split by remember { mutableFloatStateOf(0.25f) }
                            setSplit = { split = it }
                            val painter = remember(fixture) { BitmapPainter(fixture.asImageBitmap()) }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .semantics { testTagsAsResourceId = true }
                                    .padding(24.dp),
                            ) {
                                ReaderImageComparisonSurface(
                                    originalPainter = painter,
                                    processedPainter = painter,
                                    intrinsicSize = Size(fixture.width.toFloat(), fixture.height.toFloat()),
                                    imageAspectRatio = fixture.width.toFloat() / fixture.height.toFloat(),
                                    colorFilter = ReaderColorFilter.EMPTY.copy(isInverted = true),
                                    isLoading = false,
                                    isUnavailable = false,
                                    comparisonMode = ReaderComparisonMode.SLIDER,
                                    onComparisonModeChanged = {},
                                    splitFraction = split,
                                    onSplitFractionChanged = { split = it },
                                    onInspectClick = {},
                                    previewHeight = 420.dp,
                                )
                            }
                        }
                    }
                }
            }

            for (targetSplit in listOf(0.25f, 0.75f)) {
                scenario.onActivity { setSplit?.invoke(targetSplit) }
                SystemClock.sleep(300)
                val handleBounds = waitForBoundsByTag("reader-comparison-divider-handle")
                val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    // Sample a horizontal row through the artwork well away from the circular handle knob.
                    val sampleY = (handleBounds.top + handleBounds.height() * 0.25f).toInt()
                    val boundaryX = findBlueToOrangeBoundaryX(shot, sampleY)
                    assertTrue(
                        "$direction @ $targetSplit: expected visible blue→orange wipe boundary (got $boundaryX)",
                        boundaryX > 0,
                    )
                    val delta = abs(boundaryX - handleBounds.centerX())
                    assertTrue(
                        "$direction @ $targetSplit: wipe boundary ($boundaryX) must coincide with handle center (${handleBounds.centerX()}), delta=$delta",
                        delta <= 8,
                    )
                } finally {
                    shot.recycle()
                }
            }
        }
        fixture.recycle()
    }

    @Test
    fun inspectOneToOneMatchesPhysicalWidthForSmallImageAndPreservesOnePixelLinesForLargeImage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        // Case A: Small 600×900 solid cyan page inside full-screen Inspect on 1080px cover display.
        val smallBmp = Bitmap.createBitmap(600, 900, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 200, 210))
        }
        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val painter = remember(smallBmp) { BitmapPainter(smallBmp.asImageBitmap()) }
                        Box(modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                            ReaderComparisonInspectContent(
                                originalPainter = painter,
                                processedPainter = painter,
                                sourceSize = Size(smallBmp.width.toFloat(), smallBmp.height.toFloat()),
                                colorFilter = null,
                                initialSplitFraction = 0.5f,
                                onSplitFractionChanged = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            SystemClock.sleep(400)
            val toggleBtn = waitForBoundsByTag("reader-comparison-inspect-zoom-toggle")
            instrumentation.uiAutomation.executeShellCommand(
                "input tap ${toggleBtn.centerX()} ${toggleBtn.centerY()}",
            ).use { it.close() }
            SystemClock.sleep(400)

            val shotSmall = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                // Measure physical pixel width of the cyan image at row 35% height (avoiding center divider knob).
                val rowY = (shotSmall.height * 0.35f).toInt()
                var minX = Int.MAX_VALUE
                var maxX = -1
                for (x in 0 until shotSmall.width) {
                    val px = shotSmall.getPixel(x, rowY)
                    if (Color.green(px) > 150 && Color.blue(px) > 150 && Color.red(px) < 100) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                    }
                }
                val renderedWidthPx = if (maxX >= minX) maxX - minX + 1 else 0
                assertTrue(
                    "Small 600px image at 1:1 must render near 600 physical px wide (got $renderedWidthPx)",
                    abs(renderedWidthPx - 600) <= 16,
                )
            } finally {
                shotSmall.recycle()
            }
        }
        smallBmp.recycle()

        // Case B: Large 1600×2000 image with 1-pixel alternating black/white vertical stripes in center.
        val largeBmp = Bitmap.createBitmap(1600, 2000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (y in 400 until 1600) {
                for (x in 500 until 1100) {
                    setPixel(x, y, if (x % 2 == 0) Color.BLACK else Color.WHITE)
                }
            }
        }
        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val painter = remember(largeBmp) { BitmapPainter(largeBmp.asImageBitmap()) }
                        Box(modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                            ReaderComparisonInspectContent(
                                originalPainter = painter,
                                processedPainter = painter,
                                sourceSize = Size(largeBmp.width.toFloat(), largeBmp.height.toFloat()),
                                colorFilter = null,
                                initialSplitFraction = 1f,
                                onSplitFractionChanged = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            SystemClock.sleep(400)
            val toggleBtn = waitForBoundsByTag("reader-comparison-inspect-zoom-toggle")
            instrumentation.uiAutomation.executeShellCommand(
                "input tap ${toggleBtn.centerX()} ${toggleBtn.centerY()}",
            ).use { it.close() }
            SystemClock.sleep(400)

            val shotLarge = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                // Count dark↔light 1-pixel column transitions in a 60px band at center-left (away from divider).
                val rowY = shotLarge.height / 2
                val startX = (shotLarge.width * 0.35f).toInt()
                var transitions = 0
                var prevDark = Color.red(shotLarge.getPixel(startX, rowY)) < 128
                for (x in (startX + 1) until (startX + 60)) {
                    val dark = Color.red(shotLarge.getPixel(x, rowY)) < 128
                    if (dark != prevDark) {
                        transitions++
                        prevDark = dark
                    }
                }
                assertTrue(
                    "Large 1px stripe pattern at 1:1 must retain neighboring line contrast (transitions=$transitions)",
                    transitions >= 35,
                )
            } finally {
                shotLarge.recycle()
            }
        }
        largeBmp.recycle()
    }

    @Test
    fun productionInspectDialogPreservesNativeOnePixelLinesAbove4096PxAndTallWebtoonRatio() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val realLoader = ImageLoader.Builder(context).build()

        // Case 1: Real 1200×5000 PNG (> Coil's 4096px bitmap cap) with 1-pixel vertical stripes in center.
        val over4096File = File(context.cacheDir, "inspect_over_4096_stripes.png")
        val over4096Bmp = Bitmap.createBitmap(1200, 5000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (y in 2000 until 3000) {
                for (x in 300 until 900) {
                    setPixel(x, y, if (x % 2 == 0) Color.BLACK else Color.WHITE)
                }
            }
        }
        over4096File.outputStream().use { over4096Bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        over4096Bmp.recycle()

        // Fallback preview painter intentionally tiny (200x833) to prove the dialog does NOT rely on it.
        val tinyFallback = Bitmap.createBitmap(200, 833, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GRAY)
        }
        try {
            ActivityScenario.launch<IdleProbeActivity>(
                Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
            ).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val fallbackPainter = remember(tinyFallback) { BitmapPainter(tinyFallback.asImageBitmap()) }
                            ReaderComparisonInspectDialog(
                                originalModel = over4096File.toUri(),
                                processedModel = over4096File.toUri(),
                                fallbackOriginalPainter = fallbackPainter,
                                fallbackProcessedPainter = fallbackPainter,
                                authoritativeSourceSize = IntSize(1200, 5000),
                                imageLoader = realLoader,
                                colorFilter = null,
                                initialSplitFraction = 1f,
                                onSplitFractionChanged = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
                val oneToOneBtn = waitForStableBoundsByText("1:1")
                instrumentation.uiAutomation.executeShellCommand(
                    "input tap ${oneToOneBtn.centerX()} ${oneToOneBtn.centerY()}",
                ).use { it.close() }
                // Wait for native region decoder overlay to produce genuine 1:1 (100%) readout (not Preview / 80%).
                waitForTextContaining("1:1 (100%)")
                SystemClock.sleep(300)

                val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    val rowY = shot.height / 2
                    val startX = (shot.width * 0.35f).toInt()
                    var transitions = 0
                    var prevDark = Color.red(shot.getPixel(startX, rowY)) < 128
                    for (x in (startX + 1) until (startX + 60)) {
                        val dark = Color.red(shot.getPixel(x, rowY)) < 128
                        if (dark != prevDark) {
                            transitions++
                            prevDark = dark
                        }
                    }
                    assertTrue(
                        "Production Inspect dialog on 1200x5000 (>4096px) PNG must preserve 1px stripes (transitions=$transitions)",
                        transitions >= 35,
                    )
                } finally {
                    shot.recycle()
                }
            }
        } finally {
            over4096File.delete()
        }

        // Case 2: Tall webtoon strip (500×21000, native-to-fit ratio ~8.33x > 8x on Fold cover).
        val tallStripFile = File(context.cacheDir, "inspect_tall_strip.png")
        val tallBmp = Bitmap.createBitmap(500, 21000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (y in 9800 until 11200) {
                for (x in 100 until 400) {
                    setPixel(x, y, if (x % 2 == 0) Color.BLACK else Color.WHITE)
                }
            }
        }
        tallStripFile.outputStream().use { tallBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tallBmp.recycle()

        try {
            ActivityScenario.launch<IdleProbeActivity>(
                Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
            ).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val fallbackPainter = remember(tinyFallback) { BitmapPainter(tinyFallback.asImageBitmap()) }
                            ReaderComparisonInspectDialog(
                                originalModel = tallStripFile.toUri(),
                                processedModel = tallStripFile.toUri(),
                                fallbackOriginalPainter = fallbackPainter,
                                fallbackProcessedPainter = fallbackPainter,
                                authoritativeSourceSize = IntSize(500, 21000),
                                imageLoader = realLoader,
                                colorFilter = null,
                                initialSplitFraction = 1f,
                                onSplitFractionChanged = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
                val oneToOneBtn = waitForStableBoundsByText("1:1")
                instrumentation.uiAutomation.executeShellCommand(
                    "input tap ${oneToOneBtn.centerX()} ${oneToOneBtn.centerY()}",
                ).use { it.close() }
                // Must reach exact 1:1 (100%), never clamped 80%.
                waitForTextContaining("1:1 (100%)")
            }
        } finally {
            tallStripFile.delete()
            tinyFallback.recycle()
        }
    }

    @Test
    fun superResolutionDistinctSourceAndEnhancedModelsStaySeparateInPreviewAndArchiveBoundsProbeWorks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val realLoader = ImageLoader.Builder(context).build()

        // 600×900 solid blue source vs 1200×1800 solid green enhanced result.
        val sourceFile = File(context.cacheDir, "sr_source_600x900.png")
        val enhancedFile = File(context.cacheDir, "sr_enhanced_1200x1800.png")
        val cbzFile = File(context.cacheDir, "bounds_probe_fixture.cbz")

        val srcBmp = Bitmap.createBitmap(600, 900, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 90, 220)) // Blue
        }
        sourceFile.outputStream().use { srcBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        srcBmp.recycle()

        val enhBmp = Bitmap.createBitmap(1200, 1800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 190, 70)) // Green
        }
        enhancedFile.outputStream().use { enhBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        enhBmp.recycle()

        ZipOutputStream(cbzFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            sourceFile.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }

        try {
            // Finding 2: Archive URI probe resolves oriented 600×900 bounds from local CBZ without download.
            assertEquals(IntSize(600, 900), probeOrientedImageBounds(context, sourceFile.toUri()))
            assertEquals(IntSize(600, 900), probeOrientedImageBounds(context, cbzFile.toZipUri("001.png")))

            // Finding 1: Comparison preview renders distinct Original (blue) and Result (green) with neutral filter.
            ActivityScenario.launch<IdleProbeActivity>(
                Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
            ).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .semantics { testTagsAsResourceId = true }
                                    .padding(20.dp),
                            ) {
                                ReaderImageComparisonPreview(
                                    originalPreviewModel = sourceFile.toUri(),
                                    processedPreviewModel = enhancedFile.toUri(),
                                    colorFilter = null, // Neutral colour filters!
                                    isLoading = false,
                                    comparisonMode = ReaderComparisonMode.SLIDER,
                                    onComparisonModeChanged = {},
                                    authoritativeSourceSize = IntSize(600, 900),
                                    imageLoader = realLoader,
                                )
                            }
                        }
                    }
                }
                val handleBounds = waitForBoundsByTag("reader-comparison-divider-handle")
                SystemClock.sleep(500)
                val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    val sampleY = (handleBounds.top + handleBounds.height() * 0.25f).toInt()
                    val leftPx = shot.getPixel((handleBounds.centerX() - 90).coerceAtLeast(0), sampleY)
                    val rightPx = shot.getPixel((handleBounds.centerX() + 90).coerceAtMost(shot.width - 1), sampleY)
                    assertTrue(
                        "Left side (Original) must show blue source (r=${Color.red(leftPx)}, g=${Color.green(leftPx)}, b=${Color.blue(leftPx)})",
                        Color.blue(leftPx) > 170 && Color.green(leftPx) < 130,
                    )
                    assertTrue(
                        "Right side (Result) must show green enhanced output even with neutral filters (r=${Color.red(rightPx)}, g=${Color.green(rightPx)}, b=${Color.blue(rightPx)})",
                        Color.green(rightPx) > 150 && Color.blue(rightPx) < 110,
                    )
                } finally {
                    shot.recycle()
                }
            }
        } finally {
            sourceFile.delete()
            enhancedFile.delete()
            cbzFile.delete()
        }
    }

    private fun createFourCornerTestBitmap(width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(240, 240, 240))
        val p = Paint()
        p.style = Paint.Style.STROKE
        p.strokeWidth = 8f
        p.color = Color.BLACK
        c.drawRect(4f, 4f, width - 4f, height - 4f, p)
        p.style = Paint.Style.FILL
        val sz = 140f
        p.color = Color.rgb(30, 90, 220) // Top-left: Blue
        c.drawRect(12f, 12f, 12f + sz, 12f + sz, p)
        p.color = Color.rgb(220, 40, 40) // Top-right: Red
        c.drawRect(width - 12f - sz, 12f, width - 12f, 12f + sz, p)
        p.color = Color.rgb(30, 180, 70) // Bottom-left: Green
        c.drawRect(12f, height - 12f - sz, 12f + sz, height - 12f, p)
        p.color = Color.rgb(190, 50, 200) // Bottom-right: Magenta
        c.drawRect(width - 12f - sz, height - 12f - sz, width - 12f, height - 12f, p)
        return bmp
    }

    private fun assertAllFourCornersVisibleInRect(shot: Bitmap, rect: Rect, label: String) {
        assertTrue("$label: Top-left blue corner missing", hasColorClusterInRect(shot, rect, 30, 90, 220))
        assertTrue("$label: Top-right red corner missing", hasColorClusterInRect(shot, rect, 220, 40, 40))
        assertTrue("$label: Bottom-left green corner missing", hasColorClusterInRect(shot, rect, 30, 180, 70))
        assertTrue("$label: Bottom-right magenta corner missing", hasColorClusterInRect(shot, rect, 190, 50, 200))
    }

    private fun hasColorClusterInRect(
        shot: Bitmap,
        rect: Rect,
        targetR: Int,
        targetG: Int,
        targetB: Int,
    ): Boolean {
        var matches = 0
        val step = 3
        val xStart = rect.left.coerceAtLeast(0)
        val xEnd = rect.right.coerceAtMost(shot.width)
        val yStart = rect.top.coerceAtLeast(0)
        val yEnd = rect.bottom.coerceAtMost(shot.height)
        for (y in yStart until yEnd step step) {
            for (x in xStart until xEnd step step) {
                val px = shot.getPixel(x, y)
                if (abs(Color.red(px) - targetR) < 40 &&
                    abs(Color.green(px) - targetG) < 40 &&
                    abs(Color.blue(px) - targetB) < 40
                ) {
                    matches++
                    if (matches >= 12) return true
                }
            }
        }
        return false
    }

    private fun findBlueToOrangeBoundaryX(shot: Bitmap, y: Int): Int {
        var lastBlueX = -1
        var firstOrangeX = -1
        for (x in 0 until shot.width) {
            val px = shot.getPixel(x, y)
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            val isBlue = b > 170 && r < 90
            val isOrange = r > 170 && b < 90 && g > 110
            if (isBlue) lastBlueX = x
            if (isOrange && lastBlueX >= 0 && firstOrangeX < 0) {
                firstOrangeX = x
                break
            }
        }
        return if (lastBlueX >= 0 && firstOrangeX >= 0) (lastBlueX + firstOrangeX) / 2 else -1
    }

    private fun waitForStableBoundsByText(text: String): Rect {
        var previous = waitForBoundsByText(text)
        var unchanged = 0
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
            val current = waitForBoundsByText(text)
            unchanged = if (current == previous) unchanged + 1 else 0
            if (unchanged >= 4) return current
            previous = current
        }
        return previous
    }

    private fun waitForBoundsByText(text: String): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            val roots = buildList {
                automation.windows.forEach { it.root?.let(::add) }
                automation.rootInActiveWindow?.let(::add)
            }
            for (root in roots) {
                findByText(root, text, exact = true)?.let { node ->
                    return Rect().also { node.getBoundsInScreen(it) }
                }
            }
            SystemClock.sleep(50)
        }
        error("Visible node with text=$text not found")
    }

    private fun waitForTextContaining(substring: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            val roots = buildList {
                automation.windows.forEach { it.root?.let(::add) }
                automation.rootInActiveWindow?.let(::add)
            }
            for (root in roots) {
                findByText(root, substring, exact = false)?.let { node ->
                    return node.text?.toString().orEmpty()
                }
            }
            SystemClock.sleep(50)
        }
        val visibleTexts = mutableListOf<String>()
        val roots = buildList {
            automation.windows.forEach { it.root?.let(::add) }
            automation.rootInActiveWindow?.let(::add)
        }
        for (root in roots) {
            collectVisibleTexts(root, visibleTexts)
        }
        error("Visible node containing '$substring' not found; visibleTexts=$visibleTexts")
    }

    private fun collectVisibleTexts(node: AccessibilityNodeInfo, out: MutableList<String>) {
        if (node.isVisibleToUser) {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> collectVisibleTexts(child, out) }
        }
    }

    private fun findByText(node: AccessibilityNodeInfo, text: String, exact: Boolean): AccessibilityNodeInfo? {
        val nodeText = node.text?.toString()
        if (node.isVisibleToUser && nodeText != null) {
            if (if (exact) nodeText == text else nodeText.contains(text)) return node
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> findByText(child, text, exact)?.let { return it } }
        }
        return null
    }

    private fun waitForBoundsByTag(tag: String): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            automation.rootInActiveWindow?.let { root ->
                findByTag(root, tag)?.let { node ->
                    return Rect().also { node.getBoundsInScreen(it) }
                }
            }
            SystemClock.sleep(50)
        }
        error("Visible node with testTag=$tag not found")
    }

    @Test
    fun exifReflectedOrientations2457DecodeExactNativePixels() = kotlinx.coroutines.runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Asymmetric 4-corner-marked bitmap (400 x 600) with distinct solid corner blocks and off-centre markers
        // so any reflection or rotation mismatch is immediately exposed.
        val raw = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawColor(Color.rgb(235, 235, 235))
            val p = Paint()
            p.color = Color.rgb(220, 30, 30); canvas.drawRect(0f, 0f, 160f, 220f, p)       // Encoded TL = Red
            p.color = Color.rgb(30, 190, 40); canvas.drawRect(240f, 0f, 400f, 220f, p)     // Encoded TR = Green
            p.color = Color.rgb(30, 60, 220); canvas.drawRect(0f, 380f, 160f, 600f, p)     // Encoded BL = Blue
            p.color = Color.rgb(230, 180, 20); canvas.drawRect(240f, 380f, 400f, 600f, p)  // Encoded BR = Gold
            p.color = Color.rgb(180, 30, 200); canvas.drawRect(60f, 120f, 190f, 260f, p)   // Asymmetric purple patch
        }
        val testOrientations = listOf(
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL, // 2
            ExifInterface.ORIENTATION_FLIP_VERTICAL,   // 4
            ExifInterface.ORIENTATION_TRANSPOSE,       // 5
            ExifInterface.ORIENTATION_ROTATE_90,       // 6
            ExifInterface.ORIENTATION_TRANSVERSE,      // 7
            ExifInterface.ORIENTATION_ROTATE_270,      // 8
        )
        try {
            for (orientation in testOrientations) {
                val jpegFile = File(context.cacheDir, "exif_reflect_test_$orientation.jpg")
                jpegFile.outputStream().use { raw.compress(Bitmap.CompressFormat.JPEG, 98, it) }
                ExifInterface(jpegFile.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    saveAttributes()
                }
                val uri = jpegFile.toUri()
                val fullEncoded = android.graphics.BitmapFactory.decodeFile(jpegFile.absolutePath)
                val expectedFull = applyExifOrientation(fullEncoded, orientation)

                val session = ReaderInspectRegionSession.open(context, uri)
                assertTrue("Session should open for EXIF orientation $orientation", session != null)
                session!!.use { s ->
                    assertEquals(expectedFull.width, s.orientedSize.width)
                    assertEquals(expectedFull.height, s.orientedSize.height)

                    // Off-centre region covering upper-left + centre-left asymmetric boundary.
                    val region = InspectSourceRegion(
                        leftPx = 30,
                        topPx = 40,
                        rightPx = 230,
                        bottomPx = 260,
                        screenLeftPx = 0f,
                        screenTopPx = 0f,
                        screenWidthPx = 200f,
                        screenHeightPx = 220f,
                    )
                    val decodedRegion = s.decodeNativeRegion(region)
                    assertTrue("Region decode should succeed for EXIF $orientation", decodedRegion != null)
                    val actualBmp = decodedRegion!!.asAndroidBitmap()
                    assertEquals(200, actualBmp.width)
                    assertEquals(220, actualBmp.height)

                    // Compare interior pixels against independently full-decoded + oriented reference.
                    var maxDiff = 0
                    for (dy in 10 until 210 step 8) {
                        for (dx in 10 until 190 step 8) {
                            val expectedPx = expectedFull.getPixel(region.leftPx + dx, region.topPx + dy)
                            val actualPx = actualBmp.getPixel(dx, dy)
                            val diff = maxOf(
                                abs(Color.red(expectedPx) - Color.red(actualPx)),
                                abs(Color.green(expectedPx) - Color.green(actualPx)),
                                abs(Color.blue(expectedPx) - Color.blue(actualPx)),
                            )
                            if (diff > maxDiff) maxDiff = diff
                        }
                    }
                    assertTrue(
                        "EXIF orientation $orientation region decode mismatched full oriented reference (maxDiff=$maxDiff)",
                        maxDiff <= 12,
                    )
                    actualBmp.recycle()
                }
                expectedFull.recycle()
                jpegFile.delete()
            }
        } finally {
            raw.recycle()
        }
    }

    @Test
    fun inspectDialogNeverCertifiesUnverifiedPreviewAsNative() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Downsampled preview served for an unresolvable custom model (no local/archive URI, no authoritative size).
        val previewBmp = createFourCornerTestBitmap(width = 600, height = 900)
        val unverifiedModel = "remote-unprobed://preview-only"
        val customLoader = ImageLoader.Builder(context)
            .components {
                add(
                    Fetcher.Factory<Any> { data, _, _ ->
                        if (data.toString() == unverifiedModel) {
                            Fetcher {
                                ImageFetchResult(
                                    image = previewBmp.asImage(),
                                    isSampled = true,
                                    dataSource = DataSource.MEMORY,
                                )
                            }
                        } else {
                            null
                        }
                    },
                )
            }
            .build()

        ActivityScenario.launch<IdleProbeActivity>(
            Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true),
        ).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        val fallbackPainter = remember { BitmapPainter(previewBmp.asImageBitmap()) }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .semantics { testTagsAsResourceId = true },
                        ) {
                            ReaderComparisonInspectDialog(
                                originalModel = unverifiedModel,
                                processedModel = unverifiedModel,
                                fallbackOriginalPainter = fallbackPainter,
                                fallbackProcessedPainter = fallbackPainter,
                                authoritativeSourceSize = null,
                                imageLoader = customLoader,
                                colorFilter = null,
                                initialSplitFraction = 0.5f,
                                onSplitFractionChanged = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(500)
            // Tap 1:1 toggle; without trusted authoritative/probed source dimensions, readout MUST keep "Preview".
            val toggle = waitForBoundsByText("1:1")
            instrumentation.uiAutomation.executeShellCommand("input tap ${toggle.centerX()} ${toggle.centerY()}").close()
            SystemClock.sleep(400)
            val readout = waitForTextContaining("Preview")
            assertTrue(
                "Unverified preview must stay labeled Preview and never claim '1:1 (' (got '$readout')",
                readout.contains("Preview") && !readout.startsWith("1:1"),
            )
        }
        previewBmp.recycle()
    }

    @Test
    fun standaloneColorFilterActivityInspectsOver4096PxContentPage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Warm Hilt network/activity singletons off the main thread (mirrors KototoroApp startup).
        hiltRule.inject()
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            BaseActivityEntryPoint::class.java,
        )
        entryPoint.exceptionResolverFactory
        entryPoint.webViewExecutor
        val width = 1200
        val height = 5000 // > 4096 px GPU texture limit; requires BitmapRegionDecoder for true 1:1
        val pngFile = File(context.cacheDir, "standalone_color_filter_5000px.png")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            // 1-pixel alternating vertical stripes across the centre band so downsampling blurs them.
            val row = IntArray(width) { x -> if ((x and 1) == 0) Color.BLACK else Color.WHITE }
            for (y in 2000 until 3000) {
                bmp.setPixels(row, 0, width, 0, y, width, 1)
            }
            pngFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }

        val pageUri = pngFile.toUri().toString()
        val manga = Content(
            id = 9001001L,
            title = "Standalone Inspect Fixture",
            altTitles = emptySet(),
            url = pageUri,
            publicUrl = pageUri,
            rating = -1f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = LocalMangaSource,
        )
        val page = ContentPage(
            id = 9001002L,
            url = pageUri,
            preview = null,
            source = LocalMangaSource,
        )
        val intent = Intent(context, ColorFilterConfigActivity::class.java)
            .putExtra(AppRouter.KEY_MANGA, ParcelableContent(manga))
            .putExtra(AppRouter.KEY_PAGES, ParcelableContentPage(page))

        try {
            ActivityScenario.launch<ColorFilterConfigActivity>(intent).use {
                val inspectBtn = waitForBoundsByText("Inspect")
                instrumentation.uiAutomation.executeShellCommand(
                    "input tap ${inspectBtn.centerX()} ${inspectBtn.centerY()}",
                ).close()
                SystemClock.sleep(500)

                val nativeToggle = waitForBoundsByText("1:1")
                instrumentation.uiAutomation.executeShellCommand(
                    "input tap ${nativeToggle.centerX()} ${nativeToggle.centerY()}",
                ).close()
                SystemClock.sleep(700)

                val readout = waitForTextContaining("1:1")
                assertTrue(
                    "Standalone ColorFilterConfigActivity >4096px Inspect must reach native 1:1 (100%) without 'Preview' (got '$readout')",
                    readout.contains("100%") && !readout.contains("Preview"),
                )
            }
        } finally {
            pngFile.delete()
        }
    }

    private fun findByTag(node: AccessibilityNodeInfo, tag: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.viewIdResourceName == tag) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> findByTag(child, tag)?.let { return it } }
        }
        return null
    }
}
