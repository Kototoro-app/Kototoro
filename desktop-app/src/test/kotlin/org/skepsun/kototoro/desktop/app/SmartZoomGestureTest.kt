package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.ui.compose.SmartZoomGrid
import org.skepsun.kototoro.reader.ui.compose.SmartZoomModel
import org.skepsun.kototoro.reader.ui.compose.readerTapGestures

@OptIn(ExperimentalTestApi::class)
class SmartZoomGestureTest {
    @Test
    fun `hold magnifies, drag tracks the pointer and disabling restores long presses`() {
        runDesktopComposeUiTest(width = 420, height = 720) {
            val enabled = mutableStateOf(true)
            var taps = 0
            var holds = 0
            setContent {
                Canvas(Modifier.fillMaxSize().readerTapGestures(
                    onInteraction = {},
                    onTap = { taps++ },
                    onLongTap = { _, _, _ -> holds++ },
                    doubleTapSlop = 48f,
                    smartZoom = enabled.value,
                )) {
                    drawRect(Color.White)
                    drawCircle(Color.Red, 10f, Offset(120f, 490f))
                    drawCircle(Color.Blue, 10f, Offset(300f, 490f))
                }
            }
            val page = onRoot()
            fun coloredArea(red: Boolean): Int {
                val pixels = page.captureToImage().toPixelMap()
                var count = 0
                for (y in 0 until 450) for (x in 0 until 420) {
                    val pixel = pixels[x, y]
                    if (if (red) pixel.red - pixel.blue > .5f else pixel.blue - pixel.red > .5f) count++
                }
                return count
            }
            page.performMouseInput { moveTo(Offset(120f, 490f)); press() }
            mainClock.advanceTimeBy(800)
            assertTrue(coloredArea(true) > 700)
            page.performMouseInput { moveTo(Offset(300f, 490f)) }
            mainClock.advanceTimeBy(500)
            assertTrue(coloredArea(false) > 700)
            page.performMouseInput { release() }
            mainClock.advanceTimeBy(500)
            assertEquals(0, coloredArea(false))
            assertEquals(0, taps)
            assertEquals(0, holds)
            page.performMouseInput { press(); release() }
            mainClock.advanceTimeBy(500)
            assertEquals(1, taps)
            runOnIdle { enabled.value = false }
            waitForIdle()
            page.performMouseInput { press() }
            mainClock.advanceTimeBy(900)
            page.performMouseInput { release() }
            assertEquals(1, holds)
        }
    }

    @Test
    fun `holding the margin of a caption centers its ink in the lens`() {
        // The model sees the caption where it is drawn, so the screen reached it the right way up and to scale.
        val model = object : SmartZoomModel {
            override suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid {
                fun gray(x: Int, y: Int) = input[y * height / 720 * width + x * width / 420]
                assertTrue(gray(145, 460) > .9f && gray(100, 460) < .1f && gray(145, 400) < .1f)
                val columns = width / 8
                val cells = columns * (height / 8)
                val scores = FloatArray(2 * cells)
                val edges = FloatArray(8 * cells)
                listOf(Rect(195f, 475f, 225f, 505f), Rect(135f, 450f, 285f, 530f)).forEachIndexed { plane, box ->
                    val column = (box.center.x * width / 420 / 8).toInt()
                    val row = (box.center.y * height / 720 / 8).toInt()
                    val cell = row * columns + column
                    scores[plane * cells + cell] = .9f
                    listOf(
                        column * 8 + 4 - box.left * width / 420, row * 8 + 4 - box.top * height / 720,
                        box.right * width / 420 - column * 8 - 4, box.bottom * height / 720 - row * 8 - 4,
                    ).forEachIndexed { side, value -> edges[(plane * 4 + side) * cells + cell] = value }
                }
                return SmartZoomGrid(scores, edges)
            }
        }
        runDesktopComposeUiTest(width = 420, height = 720) {
            setContent {
                Canvas(Modifier.fillMaxSize().readerTapGestures(
                    onInteraction = {},
                    onTap = {},
                    onLongTap = { _, _, _ -> },
                    doubleTapSlop = 48f,
                    smartZoom = true,
                    smartZoomModel = model,
                )) {
                    drawRect(Color.Black)
                    drawRect(Color.White, Offset(135f, 450f), Size(150f, 80f))
                    drawCircle(Color.Red, 12f, Offset(210f, 490f))
                }
            }
            val page = onRoot()
            page.performMouseInput { moveTo(Offset(150f, 490f)); press() }
            mainClock.advanceTimeBy(800)
            waitUntil(timeoutMillis = 3000) {
                val center = page.captureToImage().toPixelMap()[210, 355]
                center.red - center.blue > .5f
            }
            page.performMouseInput { release() }
        }
    }

    @Test
    fun `an unsure caption is only centered when a closer look sees it too`() {
        for (confirm in listOf(true, false)) {
            var looks = 0
            val model = object : SmartZoomModel {
                override suspend fun run(input: FloatArray, width: Int, height: Int): SmartZoomGrid {
                    looks++
                    // The caption is where the picture is bright, in the whole screen as well as in the close-up.
                    val bright = input.indices.filter { input[it] > .9f }
                    val left = bright.minOf { it % width }
                    val right = bright.maxOf { it % width } + 1
                    val top = bright.first() / width
                    val bottom = bright.last() / width + 1
                    val columns = width / 8
                    val cells = columns * (height / 8)
                    val scores = FloatArray(2 * cells)
                    val edges = FloatArray(8 * cells)
                    val column = (left + right) / 16
                    val row = (top + bottom) / 16
                    if (looks == 1 || confirm) scores[row * columns + column] = .6f
                    listOf(column * 8 + 4 - left, row * 8 + 4 - top, right - column * 8 - 4, bottom - row * 8 - 4)
                        .forEachIndexed { side, value -> edges[side * cells + row * columns + column] = value.toFloat() }
                    return SmartZoomGrid(scores, edges)
                }
            }
            runDesktopComposeUiTest(width = 420, height = 720) {
                setContent {
                    Canvas(Modifier.fillMaxSize().readerTapGestures(
                        onInteraction = {},
                        onTap = {},
                        onLongTap = { _, _, _ -> },
                        doubleTapSlop = 48f,
                        smartZoom = true,
                        smartZoomModel = model,
                    )) {
                        drawRect(Color.Black)
                        drawRect(Color.White, Offset(165f, 465f), Size(90f, 50f))
                        drawCircle(Color.Red, 8f, Offset(210f, 490f))
                    }
                }
                val page = onRoot()
                page.performMouseInput { moveTo(Offset(170f, 490f)); press() }
                mainClock.advanceTimeBy(800)
                waitUntil(timeoutMillis = 3000) { looks == 2 }
                waitForIdle()
                mainClock.advanceTimeBy(1500)
                waitForIdle()
                // The lens hangs above the pointer. It centers the red dot of a caption, or else the held spot.
                val pixels = page.captureToImage().toPixelMap()
                val red = (0 until 420).filter { x -> (200 until 440).any { y -> pixels[x, y].run { red - blue > .5f } } }
                val dot = red.average()
                assertEquals(confirm, dot in 200.0..220.0) { "confirm $confirm: the dot is at $dot" }
                page.performMouseInput { release() }
                assertEquals(2, looks)
            }
        }
    }

    @Test
    fun `dragging the lens keeps the page still for touch and the right mouse button`() {
        runDesktopComposeUiTest(width = 420, height = 720) {
            val list = LazyListState()
            var secondaryTaps = 0
            setContent {
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().readerTapGestures(
                        onInteraction = {},
                        onTap = {},
                        onLongTap = { _, _, _ -> },
                        doubleTapSlop = 48f,
                        onSecondaryTap = { _, _, _ -> secondaryTaps++ },
                        smartZoom = true,
                    ),
                ) {
                    items(20) { Box(Modifier.fillMaxWidth().height(200.dp)) }
                }
            }
            fun offset() = list.firstVisibleItemIndex * 10_000 + list.firstVisibleItemScrollOffset
            val page = onRoot()
            page.performTouchInput { down(Offset(200f, 600f)) }
            mainClock.advanceTimeBy(800)
            page.performTouchInput { repeat(5) { moveBy(Offset(0f, -60f)) }; up() }
            waitForIdle()
            assertEquals(0, offset())

            page.performMouseInput { moveTo(Offset(200f, 600f)); press(MouseButton.Secondary) }
            mainClock.advanceTimeBy(300)
            page.performMouseInput { moveTo(Offset(200f, 300f)); release(MouseButton.Secondary); exit() }
            waitForIdle()
            assertEquals(0, offset())
            assertEquals(0, secondaryTaps)

            // A plain swipe still scrolls once the lens is gone.
            mainClock.advanceTimeBy(1000)
            page.performTouchInput { swipe(Offset(200f, 600f), Offset(200f, 200f), 150) }
            waitForIdle()
            assertTrue(offset() > 0)
        }
    }
}
