package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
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
