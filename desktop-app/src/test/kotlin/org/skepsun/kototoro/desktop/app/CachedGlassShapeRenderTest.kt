package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class CachedGlassShapeRenderTest {

    private fun emptyAutoBackdrop(): Backdrop = object : Backdrop {
        override val isCoordinatesDependent: Boolean = false
        override val prefersAutoCompositing: Boolean = true
        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
        ) = Unit
    }

    @Test
    fun `onDrawBackdrop base fill covers full blurred surface uniformly across all quality presets`() {
        val previousScale = BackdropQuality.inputScale
        try {
            for (scale in listOf(BackdropQuality.QUALITY, BackdropQuality.BALANCED, BackdropQuality.PERFORMANCE)) {
                BackdropQuality.inputScale = scale
                runDesktopComposeUiTest(width = 400, height = 400) {
                    val base = emptyAutoBackdrop()
                    val cached = CachedGlassShape(RoundedRectangle(20.dp))
                    setContent {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .drawBackdrop(
                                        backdrop = base,
                                        shape = { cached },
                                        effects = {
                                            vibrancy()
                                            blur(16.dp.toPx())
                                        },
                                        highlight = null,
                                        shadow = null,
                                        onDrawBackdrop = { drawBackdrop ->
                                            drawRect(Color.White)
                                            drawBackdrop()
                                        },
                                    ),
                            )
                        }
                    }
                    waitForIdle()
                    val pixels = onRoot().captureToImage().toPixelMap()
                    for ((x, y) in listOf(30 to 30, 100 to 100, 350 to 100, 100 to 350, 350 to 350, 370 to 370)) {
                        assertEquals(
                            1f,
                            pixels[x, y].red,
                            0.02f,
                            "scale=$scale expected uniform opaque pre-blur fill at ($x,$y)",
                        )
                    }
                }
            }
        } finally {
            BackdropQuality.inputScale = previousScale
        }
    }

    @Test
    fun `menu onDrawBehind base plate stays uniform across Quality, Balanced, and Performance`() {
        val previousScale = BackdropQuality.inputScale
        try {
            for (scale in listOf(BackdropQuality.QUALITY, BackdropQuality.BALANCED, BackdropQuality.PERFORMANCE)) {
                BackdropQuality.inputScale = scale
                runDesktopComposeUiTest(width = 400, height = 400) {
                    val base = emptyAutoBackdrop()
                    val cached = CachedGlassShape(RoundedRectangle(20.dp))
                    setContent {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .drawBackdrop(
                                        backdrop = base,
                                        shape = { cached },
                                        effects = {
                                            vibrancy()
                                            blur(16.dp.toPx())
                                        },
                                        highlight = null,
                                        shadow = null,
                                        onDrawBehind = {
                                            drawRect(Color.White.copy(alpha = 0.48f))
                                        },
                                        onDrawSurface = {
                                            drawRect(Color.White.copy(alpha = 0.62f))
                                        },
                                    ),
                            )
                        }
                    }
                    waitForIdle()
                    val pixels = onRoot().captureToImage().toPixelMap()
                    val expected = 0.62f + 0.48f * (1f - 0.62f) // 0.8024
                    assertEquals(expected, pixels[100, 100].red, 0.02f, "scale=$scale top-left sample")
                    assertEquals(expected, pixels[350, 100].red, 0.02f, "scale=$scale top-right sample")
                    assertEquals(expected, pixels[350, 350].red, 0.02f, "scale=$scale bottom-right sample")
                }
            }
        } finally {
            BackdropQuality.inputScale = previousScale
        }
    }

    @Test
    fun `CachedGlassShape contains and outside-corner routing match curved outline on all corners`() {
        val density = Density(1f)
        for (style in listOf(RoundedCornerStyle.Continuous, RoundedCornerStyle.Circular)) {
            val shape = CachedGlassShape(RoundedRectangle(28.dp, style))
            val fullSize = Size(250f, 250f)

            // All 4 corners outside the curve at full height
            assertFalse(shape.contains(Offset(2f, 2f), fullSize, density), "$style top-left outside")
            assertFalse(shape.contains(Offset(248f, 2f), fullSize, density), "$style top-right outside")
            assertFalse(shape.contains(Offset(2f, 248f), fullSize, density), "$style bottom-left outside")
            assertFalse(shape.contains(Offset(248f, 248f), fullSize, density), "$style bottom-right outside")

            // Just inside the top-left corner curve and center
            assertTrue(shape.contains(Offset(20f, 20f), fullSize, density), "$style inside curve")
            assertTrue(shape.contains(Offset(125f, 125f), fullSize, density), "$style center")

            // Peek height: top corners still outside
            assertFalse(shape.contains(Offset(2f, 2f), fullSize, density, visibleHeightPx = 120f))
            assertFalse(shape.contains(Offset(248f, 2f), fullSize, density, visibleHeightPx = 120f))

            // Small non-fitting size falls back to exact outline sampling
            val smallSize = Size(40f, 40f)
            assertFalse(shape.contains(Offset(1f, 1f), smallSize, density), "$style small corner outside")
            assertTrue(shape.contains(Offset(20f, 20f), smallSize, density), "$style small center inside")
        }

        // Compose UI hit test verifying outside-corner taps route to dismissal while inside taps stay inside
        runDesktopComposeUiTest(width = 250, height = 250) {
            var outsideDismisses = 0
            var insideTaps = 0
            val mask = CachedGlassShape(RoundedRectangle(28.dp))
            setContent {
                Box(
                    Modifier
                        .size(250.dp)
                        .then(mask.clip())
                        .pointerInput(mask) {
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial,
                                )
                                if (!mask.contains(down.position, size.toSize(), this)) {
                                    down.consume()
                                    val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                    if (up != null) {
                                        up.consume()
                                        outsideDismisses++
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) { detectTapGestures { insideTaps++ } }
                        .background(Color.White),
                )
            }
            onRoot().performTouchInput { click(Offset(2f, 2f)) }
            onRoot().performTouchInput { click(Offset(248f, 2f)) }
            onRoot().performTouchInput { click(Offset(2f, 248f)) }
            onRoot().performTouchInput { click(Offset(248f, 248f)) }
            onRoot().performTouchInput { click(Offset(20f, 20f)) }
            onRoot().performTouchInput { click(Offset(125f, 125f)) }
            waitForIdle()
            assertEquals(4, outsideDismisses)
            assertEquals(2, insideTaps)
        }
    }

    @Test
    fun `CachedGlassShape highlight mask supports both Continuous and Circular outlines without throwing`() {
        for (style in listOf(RoundedCornerStyle.Continuous, RoundedCornerStyle.Circular)) {
            runDesktopComposeUiTest(width = 240, height = 240) {
                val shape = CachedGlassShape(RoundedRectangle(20.dp, style))
                val base = emptyAutoBackdrop()
                setContent {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawBackdrop(
                                backdrop = base,
                                shape = { shape },
                                effects = {},
                                shadow = null,
                            ),
                    )
                }
                waitForIdle()
                onRoot().captureToImage()
            }
        }
    }
}
