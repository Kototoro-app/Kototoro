package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPageLayer
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressBar
import java.io.File

@OptIn(ExperimentalTestApi::class)
class ReaderPageRulerTest {
    @Test
    fun menuBlurSwitchClearsBothEdgesIncludingTheTintFallback() {
        for (blurEnabled in listOf(true, false)) runDesktopComposeUiTest(width = 320, height = 540) {
            var hidden by mutableStateOf(false)
            setContent {
                Box(Modifier.fillMaxSize()) {
                    ReaderPageLayer(
                        controlsVisible = true,
                        glassBackdrop = null,
                        blurEnabled = blurEnabled,
                        hideMenuBlur = hidden,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(Color.White)
                            drawRect(Color.Black, size = size.copy(width = size.width / 2))
                        }
                    }
                }
            }

            fun checkPage(clear: Boolean) {
                val pixels = onRoot().captureToImage().toPixelMap()
                val x = pixels.width / 2
                assertEquals(Color.White, pixels[x, pixels.height / 2])
                for (y in listOf(4, pixels.height - 5)) {
                    assertEquals(clear, pixels[x, y] == Color.White && pixels[x - 1, y] == Color.Black)
                }
            }
            checkPage(clear = false)
            runOnIdle { hidden = true }
            checkPage(clear = true)
            runOnIdle { hidden = false }
            checkPage(clear = false)
        }
    }

    @Test
    fun movingAPanelAboveThePageDoesNotRecordThePageAgain() = runDesktopComposeUiTest(width = 320, height = 540) {
        var panelTop by mutableIntStateOf(400)
        var pageDraws = 0
        var panelDraws = 0
        // Its own composable, so moving the panel never recomposes the page.
        val panel: @Composable () -> Unit = {
            Canvas(Modifier.padding(top = panelTop.dp).fillMaxSize()) {
                panelDraws++
                drawRect(Color.Black)
            }
        }
        setContent {
            Box(Modifier.fillMaxSize()) {
                ReaderPageLayer(controlsVisible = true, glassBackdrop = rememberLayerBackdrop()) {
                    Canvas(Modifier.fillMaxSize()) {
                        pageDraws++
                        drawRect(Color.White)
                    }
                }
                panel()
            }
        }
        waitForIdle()
        val firstPageDraws = pageDraws
        val firstPanelDraws = panelDraws
        assertTrue(firstPageDraws > 0)
        for (top in 360 downTo 200 step 40) {
            runOnIdle { panelTop = top }
            waitForIdle()
        }
        assertTrue(panelDraws >= firstPanelDraws + 5)
        assertEquals(firstPageDraws, pageDraws)
    }

    @Test
    fun edgeBlurFollowsAPageThatMovesInItsOwnLayer() = runDesktopComposeUiTest(width = 320, height = 540) {
        var shift by mutableIntStateOf(320)
        setContent {
            Box(Modifier.fillMaxSize()) {
                ReaderPageLayer(controlsVisible = true, glassBackdrop = rememberLayerBackdrop()) {
                    Canvas(Modifier.fillMaxSize()) { drawRect(Color.White) }
                    // Page turns and panning only change a nested layer, as the paged readers do.
                    Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = shift.toFloat() }) {
                        drawRect(Color.Black)
                    }
                }
            }
        }

        fun edges(): List<Float> {
            val pixels = onRoot().captureToImage().toPixelMap()
            return listOf(4, pixels.height - 5).map { pixels[pixels.width / 2, it].red }
        }
        val white = edges()
        runOnIdle { shift = 0 }
        val black = edges()
        runOnIdle { shift = 320 }
        val whiteAgain = edges()
        for (edge in 0..1) {
            assertTrue(white[edge] - black[edge] > 0.1f, "edge $edge stayed at ${white[edge]} -> ${black[edge]}")
            assertEquals(white[edge], whiteAgain[edge], 0.01f)
        }
    }

    @Test
    fun scrubKeepsReleasedPageUntilHostCatchesUp() = runDesktopComposeUiTest(width = 480, height = 320) {
        var page by mutableIntStateOf(2)
        var live by mutableStateOf(false)
        var target = 2
        val starts = mutableListOf<Int>()
        val samples = mutableListOf<Int>()
        val commits = mutableListOf<Int>()
        setContent {
            MaterialTheme {
                ReaderProgressBar(
                    value = page.toFloat(),
                    max = 100f,
                    onValueChange = { target = it.toInt() },
                    onValueChangeFinished = { commits.add(target) },
                    onValueChangeStarted = { starts.add(page) },
                    onLiveSeek = if (live) ({ samples.add(it); page = it }) else null,
                    onPreviousChapter = {},
                    onNextChapter = {},
                    previousDescription = "Previous",
                    nextDescription = "Next",
                    pageRuler = true,
                    animationsEnabled = false,
                )
            }
        }
        val slider = onNodeWithTag("reader-page-slider")
        val wheel = onNodeWithTag("reader-page-ruler")
        slider.performTouchInput { down(center) }
        waitForIdle()
        assertTrue(samples.isEmpty() && commits.isEmpty())
        slider.performTouchInput { up() }
        waitForIdle()
        slider.assertRangeInfoEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo(50f, 0f..100f))
        assertEquals(listOf(50), commits)
        runOnIdle { page = 50 }
        waitForIdle()
        wheel.performTouchInput { swipe(center, center - Offset(100f, 0f)) }
        waitForIdle()
        assertTrue(target > 50)
        slider.assertRangeInfoEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo(target.toFloat(), 0f..100f))
        runOnIdle { page = target; live = true }
        waitForIdle()
        slider.performTouchInput { down(center + Offset(100f, 0f)) }
        waitForIdle()
        assertTrue(samples.last() > 60)
        assertEquals(2, commits.size)
        slider.performTouchInput { up() }
        waitForIdle()
        wheel.performTouchInput { down(center); moveBy(Offset(100f, 0f)) }
        waitForIdle()
        assertTrue(samples.last() < commits.last())
        wheel.performTouchInput { up() }
        waitForIdle()
        assertEquals(samples.last(), commits.last())
        assertEquals(listOf(2) + commits.dropLast(1), starts)
    }

    @Test
    fun wheelSpringsToTheCommittedPageBeforeHostAcknowledgement() = runDesktopComposeUiTest(width = 480, height = 320) {
        var page by mutableIntStateOf(20)
        var target = page
        val commits = mutableListOf<Int>()
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    ReaderProgressBar(
                        value = page.toFloat(),
                        max = 40f,
                        onValueChange = { target = it.toInt() },
                        onValueChangeFinished = { commits.add(target) },
                        onPreviousChapter = {},
                        onNextChapter = {},
                        previousDescription = "Previous",
                        nextDescription = "Next",
                        pageRuler = true,
                    )
                }
            }
        }
        val wheel = onNodeWithTag("reader-page-ruler")
        val slider = onNodeWithTag("reader-page-slider")
        fun frame(): IntArray {
            val image = wheel.captureToImage()
            return IntArray(image.width * image.height).also { image.readPixels(it) }
        }
        fun position() = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        waitForIdle()
        mainClock.autoAdvance = false
        // Release on either side of a page. The logical value must commit immediately, while
        // the rendered wheel must still pass through intermediate frames in both directions.
        for (offset in listOf(-1.65f, 1.65f)) {
            val destination = page + offset
            wheel.performTouchInput { down(center); moveBy(Offset(-offset * 34f, 0f)) }
            mainClock.advanceTimeBy(80)
            val adjustment = (position() - destination) * 34f
            wheel.performTouchInput { moveBy(Offset(adjustment, 0f)) }
            mainClock.advanceTimeBy(80)
            assertEquals(destination, position(), 0.01f)
            val held = frame()
            wheel.performTouchInput { up() }
            mainClock.advanceTimeBy(80)
            slider.assertRangeInfoEquals(ProgressBarRangeInfo(target.toFloat(), 0f..40f))
            val rolling = frame()
            mainClock.advanceTimeBy(500)
            val settled = frame()
            assertTrue(!held.contentEquals(rolling), "wheel should start moving after release")
            assertTrue(!rolling.contentEquals(settled), "wheel should not snap to its final frame")
            runOnIdle { page = target }
            mainClock.advanceTimeBy(100)
            assertTrue(settled.contentEquals(frame()), "pager acknowledgement should not restart motion")
        }
        assertEquals(listOf(18, 20), commits)
        mainClock.autoAdvance = true
    }

    @Test
    fun narrowReader() = exerciseControls(320, 540)

    @Test
    fun wideReader() = exerciseControls(760, 360)

    @Test
    fun phoneReader() = exerciseControls(1080, 640, 2.625f)

    @Test
    fun phoneReaderLightTheme() = runDesktopComposeUiTest(width = 1080, height = 640) {
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF0789FF))) {
                val backdrop = rememberLayerBackdrop()
                CompositionLocalProvider(
                    LocalLiquidGlassBackdrop provides backdrop,
                    LocalDensity provides Density(2.625f),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        ReaderPageLayer(controlsVisible = true, glassBackdrop = backdrop) {
                            val paper = Brush.horizontalGradient(
                                0f to Color.Black, 0.5f to Color.Black, 0.5f to Color.White, 1f to Color.White,
                            )
                            Canvas(Modifier.fillMaxSize()) { drawRect(paper) }
                        }
                        ReaderProgressBar(
                            value = 124f,
                            max = 250f,
                            onValueChange = {},
                            onValueChangeFinished = {},
                            onPreviousChapter = {},
                            onNextChapter = {},
                            previousDescription = "Previous",
                            nextDescription = "Next",
                            pageRuler = true,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        onNodeWithTag("reader-page-ruler").assertIsDisplayed()
        val image = onRoot().captureToImage()
        Image.makeFromBitmap(image.asSkiaBitmap()).use { bitmap ->
            bitmap.encodeToData()?.use { File("build/reader-ruler-light-theme-125.png").writeBytes(it.bytes) }
        }
    }

    @Test
    fun horizontalProgressFollowsBookDirection() = runDesktopComposeUiTest(width = 840, height = 360) {
        var reversed by mutableStateOf(false)
        var page by mutableIntStateOf(12)
        var target = page
        var chapter = 1
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF0789FF))) {
                val backdrop = rememberLayerBackdrop()
                CompositionLocalProvider(
                    LocalLiquidGlassBackdrop provides backdrop,
                    LocalDensity provides Density(2f),
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        ReaderPageLayer(controlsVisible = true, glassBackdrop = backdrop) {
                            Canvas(Modifier.fillMaxSize()) { drawRect(Color.DarkGray) }
                        }
                        ReaderProgressBar(
                            value = page.toFloat(),
                            max = 48f,
                            onValueChange = { target = it.toInt() },
                            onValueChangeFinished = { page = target },
                            onPreviousChapter = { chapter-- },
                            onNextChapter = { chapter++ },
                            previousDescription = "Previous",
                            nextDescription = "Next",
                            pageRuler = true,
                            rightToLeft = reversed,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        )
                    }
                }
            }
        }
        val wheel = onNodeWithTag("reader-page-ruler")
        val slider = onNodeWithTag("reader-page-slider")
        val next = onNodeWithTag("reader-next-chapter")
        val previous = onNodeWithTag("reader-previous-chapter")
        fun nextOnLeft() = next.fetchSemanticsNode().boundsInRoot.center.x <
            previous.fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(!nextOnLeft())
        runOnIdle { reversed = true }
        waitForIdle()
        assertTrue(nextOnLeft())
        assertEquals(12, page)
        val frame = onRoot().captureToImage()
        Image.makeFromBitmap(frame.asSkiaBitmap()).use { bitmap ->
            bitmap.encodeToData()?.use { File("build/reader-ruler-rtl.png").writeBytes(it.bytes) }
        }
        val pixels = frame.toPixelMap()
        val track = slider.fetchSemanticsNode().boundsInRoot
        val y = track.center.y.toInt()
        assertTrue(pixels[(track.right - 80f).toInt(), y].blue > 0.9f)
        assertTrue(pixels[(track.left + 80f).toInt(), y].blue < 0.8f)
        wheel.performTouchInput { click(center - Offset(94f, 0f)) }
        waitForIdle()
        assertEquals(13, page)
        wheel.performTouchInput { swipe(center - Offset(80f, 0f), center + Offset(80f, 0f)) }
        waitForIdle()
        assertTrue(page > 13)
        slider.performTouchInput { click(Offset(right - 8f, centerY)) }
        waitForIdle()
        assertEquals(0, page)
        slider.performTouchInput { swipe(Offset(right - 8f, centerY), center) }
        waitForIdle()
        assertEquals(24, page)
        slider.performTouchInput { click(Offset(8f, centerY)) }
        waitForIdle()
        assertEquals(48, page)
        assertEquals(1, chapter)
        next.performClick()
        assertEquals(2, chapter)
        previous.performClick()
        assertEquals(1, chapter)
        runOnIdle { reversed = false }
        waitForIdle()
        assertTrue(!nextOnLeft())
        assertEquals(48, page)
        slider.performTouchInput { click(Offset(8f, centerY)) }
        waitForIdle()
        assertEquals(0, page)
    }

    @Test
    fun webtoonEdges() = exerciseSideControls(wheelOnLeft = false)

    @Test
    fun mirroredWebtoonEdges() = exerciseSideControls(wheelOnLeft = true)

    private fun exerciseSideControls(wheelOnLeft: Boolean) = runDesktopComposeUiTest(width = 720, height = 1440) {
        var page by mutableIntStateOf(124)
        var target = page
        var chapter = 1
        var pageTaps = 0
        var commits = 0
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF0789FF))) {
                val backdrop = rememberLayerBackdrop()
                CompositionLocalProvider(
                    LocalLiquidGlassBackdrop provides backdrop,
                    LocalDensity provides Density(2f),
                    LocalLayoutDirection provides if (wheelOnLeft) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        ReaderPageLayer(controlsVisible = true, glassBackdrop = backdrop) {
                            Canvas(Modifier.fillMaxSize().clickable { pageTaps++ }) {
                                drawRect(
                                    Brush.verticalGradient(
                                        0f to Color.Black, 0.5f to Color.Black, 0.5f to Color.White, 1f to Color.White,
                                    ),
                                )
                            }
                        }
                        ReaderProgressBar(
                            value = page.toFloat(),
                            max = 250f,
                            onValueChange = { target = it.toInt() },
                            onValueChangeFinished = { page = target; commits++ },
                            onPreviousChapter = { chapter-- },
                            onNextChapter = { chapter++ },
                            previousDescription = "Previous",
                            nextDescription = "Next",
                            pageRuler = true,
                            vertical = true,
                            wheelOnLeft = wheelOnLeft,
                            animationsEnabled = !wheelOnLeft,
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp)
                                .height(if (wheelOnLeft) 200.dp else 432.dp),
                        )
                    }
                }
            }
        }
        val ruler = onNodeWithTag("reader-page-ruler").assertIsDisplayed()
        val line = onNodeWithTag("reader-page-slider").assertIsDisplayed()
        val wheelBounds = ruler.fetchSemanticsNode().boundsInRoot
        val sliderBounds = line.fetchSemanticsNode().boundsInRoot
        assertEquals(wheelOnLeft, wheelBounds.center.x < 360f)
        assertEquals(!wheelOnLeft, sliderBounds.center.x < 360f)
        assertTrue(sliderBounds.height > sliderBounds.width)
        val previous = onNodeWithTag("reader-previous-chapter")
        val next = onNodeWithTag("reader-next-chapter")
        assertTrue(previous.fetchSemanticsNode().boundsInRoot.bottom <= wheelBounds.top + 1f)
        assertTrue(next.fetchSemanticsNode().boundsInRoot.top >= wheelBounds.bottom - 1f)
        fun captureSide(suffix: String) = onRoot().captureToImage().also { frame ->
            Image.makeFromBitmap(frame.asSkiaBitmap()).use { image ->
                image.encodeToData()?.use { File("build/reader-ruler-side-$suffix.png").writeBytes(it.bytes) }
            }
        }
        onRoot().performTouchInput { click(center) }
        waitForIdle()
        assertEquals(1, pageTaps)
        assertEquals(0, commits)
        val pixels = captureSide(if (wheelOnLeft) "compact" else "125").toPixelMap()
        if (!wheelOnLeft) {
            // The first graduations on either side must stand out against black and white
            // paper. Sample the glass beside the inactive track, away from the thumb.
            val x = wheelBounds.center.x.toInt()
            val y = wheelBounds.center.y.toInt()
            val band = 190..210
            assertTrue(band.maxOf { pixels[x, y - it].red } > 0.25f)
            assertTrue(band.minOf { pixels[x, y + it].red } < 0.6f)
            val rail = sliderBounds.center.x.toInt()
            assertTrue(pixels[rail + 18, y + 150].red < 0.9f)
            assertTrue(pixels[rail, y + 150].red > pixels[rail + 18, y + 150].red + 0.08f)
            ruler.performTouchInput { click(center + Offset(0f, 68f)) }
            waitForIdle()
            assertEquals(125, page)
            ruler.performTouchInput { swipe(center + Offset(0f, 80f), center - Offset(0f, 80f)) }
            waitForIdle()
            assertTrue(page > 125)
            assertEquals(2, commits)
        }
        line.performTouchInput { click(Offset(centerX, 2f)) }
        waitForIdle()
        assertEquals(0, page)
        line.performTouchInput {
            down(center)
            moveTo(Offset(centerX, height * 0.75f))
        }
        waitForIdle()
        assertEquals(0, page)
        assertTrue(target in 180..220)
        if (!wheelOnLeft) captureSide("pressed")
        line.performTouchInput { up() }
        waitForIdle()
        assertEquals(target, page)
        line.performTouchInput { click(Offset(centerX, bottom - 2f)) }
        waitForIdle()
        assertEquals(250, page)
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        waitForIdle()
        assertEquals(12, page)
        assertEquals(1, chapter)
        assertEquals(1, pageTaps)
        if (!wheelOnLeft) captureSide("13")
        next.performClick()
        assertEquals(2, chapter)
        previous.performClick()
        assertEquals(1, chapter)
    }

    private fun exerciseControls(width: Int, height: Int, density: Float = 1f) = runDesktopComposeUiTest(
        width = width,
        height = height,
    ) {
        var page by mutableIntStateOf(8)
        var target = page
        var commits = 0
        var chapter = 1
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF0789FF))) {
                val backdrop = rememberLayerBackdrop()
                CompositionLocalProvider(
                    LocalLiquidGlassBackdrop provides backdrop,
                    LocalDensity provides Density(density),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        ReaderPageLayer(controlsVisible = true, glassBackdrop = backdrop) {
                            val paper = Brush.horizontalGradient(
                                0f to Color.Black, 0.5f to Color.Black, 0.5f to Color.White, 1f to Color.White,
                            )
                            Canvas(Modifier.fillMaxSize()) {
                                drawRect(paper)
                                // Fine details away from the centre should be resolved through the lenses.
                                if (density > 1f) {
                                    for (i in -1..1) {
                                        drawLine(
                                            Color.Gray,
                                            Offset(i * 80f, size.height * 0.58f),
                                            Offset(370f + i * 80f, size.height),
                                            16f,
                                        )
                                    }
                                }
                            }
                        }
                        ReaderProgressBar(
                            value = page.toFloat(),
                            max = if (density > 1f) 250f else 26f,
                            onValueChange = { target = it.toInt() },
                            onValueChangeFinished = { page = target; commits++ },
                            onPreviousChapter = { chapter-- },
                            onNextChapter = { chapter++ },
                            previousDescription = "Previous",
                            nextDescription = "Next",
                            pageRuler = true,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
        val ruler = onNodeWithTag("reader-page-ruler").assertIsDisplayed()
        val line = onNodeWithTag("reader-page-slider").assertIsDisplayed()
        fun capture(name: String) = onRoot().captureToImage().also { image ->
            Image.makeFromBitmap(image.asSkiaBitmap()).use { bitmap ->
                bitmap.encodeToData()?.use { File("build/reader-ruler-$name.png").writeBytes(it.bytes) }
            }
        }
        val pixels = capture("$width").toPixelMap()
        for (y in listOf(2, height - 3)) {
            assertTrue(pixels[4, y].red > 0.08f)
            assertTrue(pixels[width - 5, y].red < 0.9f)
        }
        assertEquals(Color.Black, pixels[4, height / 2])
        assertEquals(Color.White, pixels[width - 5, height / 2])
        if (density > 1f) {
            line.performTouchInput {
                down(center)
                moveTo(center + Offset(100f, 0f))
            }
            waitForIdle()
            capture("pressed")
            line.performTouchInput { up() }
            waitForIdle()
            assertTrue(page > 8)
            line.performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
            waitForIdle()
            assertEquals(9, page)
            capture("10")
            for (number in listOf(11, 13, 34, 78, 99, 100, 125)) {
                line.performSemanticsAction(SemanticsActions.SetProgress) { it(number - 1f) }
                waitForIdle()
                assertEquals(number - 1, page)
                val frame = capture("$number")
                if (number == 125) {
                    // Measure the bright strokes on the black half of the test page.
                    val image = frame.toPixelMap()
                    val centerY = ruler.fetchSemanticsNode().boundsInRoot.center.y.toInt()
                    fun inkBounds(start: Int, end: Int): Pair<Float, Float> {
                        val left = width / 2 + (start * density).toInt()
                        val right = width / 2 + (end * density).toInt()
                        val radius = (28 * density).toInt()
                        val rows = (centerY - radius..centerY + radius).filter { y ->
                            (left..right).any { x -> image[x, y].red > 0.35f }
                        }
                        assertTrue(rows.isNotEmpty(), "No bright numeral pixels in x=$start..$end dp")
                        return (rows.first() - centerY) / density to (rows.last() - centerY) / density
                    }
                    fun inkHeight(start: Int, end: Int): Float {
                        val (top, bottom) = inkBounds(start, end)
                        return bottom - top + 1f / density
                    }
                    val (currentTop, currentBottom) = inkBounds(-26, -10)
                    val current = currentBottom - currentTop + 1f / density
                    val near = inkHeight(-48, -36)
                    val far = inkHeight(-72, -60)
                    assertTrue(current in 22f..28f, "Selected digit height was $current dp")
                    assertTrue(
                        kotlin.math.abs(currentTop + currentBottom) < 2.0f,
                        "Selected digit vertical symmetry off: top=$currentTop bottom=$currentBottom",
                    )
                    assertTrue(current > near + 3f && near > far + 2f, "Digit heights were $current, $near, $far")
                }
            }
            // Tap the visible "126" beside the enlarged current number.
            ruler.performTouchInput { click(center + Offset(60f * density, 0f)) }
            waitForIdle()
            assertEquals(125, page)
            assertEquals(1, chapter)
            // Capture an active fractional mid-drag position between pages 125 and 126.
            line.performSemanticsAction(SemanticsActions.SetProgress) { it(124f) }
            waitForIdle()
            ruler.performTouchInput {
                down(center)
                moveBy(Offset(-17f * density, 0f))
            }
            waitForIdle()
            capture("125-mid-drag")
            ruler.performTouchInput { cancel() }
            waitForIdle()
            assertEquals(124, page)
            return@runDesktopComposeUiTest
        }
        ruler.performTouchInput {
            down(center)
            moveTo(center - Offset(65f, 0f))
            cancel()
        }
        waitForIdle()
        assertEquals(8, page)
        assertEquals(0, commits)
        ruler.performTouchInput { swipe(center + Offset(44f, 0f), center - Offset(44f, 0f)) }
        waitForIdle()
        assertTrue(page > 8)
        assertEquals(1, commits)
        assertEquals(1, chapter)
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        waitForIdle()
        assertEquals(0, page)
        line.performTouchInput { swipe(Offset(12f, centerY), center) }
        waitForIdle()
        assertTrue(page in 11..15, "drag page=$page target=$target commits=$commits")
        line.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        waitForIdle()
        ruler.performMouseInput { click(center - Offset(28f, 0f)) }
        waitForIdle()
        assertEquals(0, page)
        ruler.performMouseInput { click(center + Offset(28f, 0f)) }
        waitForIdle()
        assertEquals(1, page)
        line.performTouchInput { click(Offset(right - 12f, centerY)) }
        waitForIdle()
        assertEquals(26, page, "tap target=$target commits=$commits bounds=${line.fetchSemanticsNode().boundsInRoot}")
        ruler.performTouchInput { swipeLeft() }
        waitForIdle()
        assertEquals(26, page)
        assertEquals(1, chapter)
        onNodeWithTag("reader-next-chapter").performClick()
        waitForIdle()
        assertEquals(2, chapter)
        onNodeWithTag("reader-previous-chapter").performClick()
        waitForIdle()
        assertEquals(1, chapter)
    }
}
