package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.ResizingBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.glass.dismissOnGlassCornerTap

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

    /** Size of the picture that gets blurred for a surface of 200 x 1000 pixels. */
    private fun filteredInputSize(backdropOf: (Backdrop) -> Backdrop): Size {
        var input = Size.Unspecified
        val base = object : Backdrop by emptyAutoBackdrop() {
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) {
                input = size
            }
        }
        runDesktopComposeUiTest(width = 200, height = 1000) {
            val backdrop = backdropOf(base)
            setContent {
                Box(
                    Modifier.fillMaxSize().drawBackdrop(
                        backdrop = backdrop,
                        shape = { RoundedCornerShape(28.dp) },
                        effects = {},
                        highlight = null,
                        shadow = null,
                    ),
                )
            }
            waitForIdle()
            onRoot().captureToImage()
        }
        return input
    }

    @Test
    fun `only the visible top of a partly shown sheet is blurred`() {
        val whole = filteredInputSize { it }
        val peeking = filteredInputSize {
            object : Backdrop by it, BottomClippedBackdrop {
                override val visibleHeightPx: Float = 100f
            }
        }
        assertEquals(Size(200f, 1000f), whole)
        assertEquals(Size(200f, 256f), peeking)
    }

    @Test
    fun `a growing surface blurs an area of its largest size from the start`() {
        val growing = filteredInputSize {
            object : Backdrop by it, ResizingBackdrop {
                override val largestSize: Size = Size(500f, 1200f)
            }
        }
        val beyondLargest = filteredInputSize {
            object : Backdrop by it, ResizingBackdrop {
                override val largestSize: Size = Size(100f, 900f)
            }
        }
        assertEquals(Size(500f, 1200f), growing)
        assertEquals(Size(200f, 1000f), beyondLargest)
    }

    @Test
    fun `rim and shadow look the same without a buffer`() {
        val size = 400
        fun render(isUnbuffered: Boolean): PixelMap {
            lateinit var pixels: PixelMap
            runDesktopComposeUiTest(width = size, height = size) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2.625f)) {
                        Box(Modifier.fillMaxSize().background(Color.Gray).padding(24.dp)) {
                            Box(
                                Modifier.fillMaxSize().drawBackdrop(
                                    backdrop = emptyAutoBackdrop(),
                                    shape = { RoundedCornerShape(28.dp) },
                                    effects = {},
                                    highlight = { Highlight(isUnbuffered = isUnbuffered) },
                                    shadow = { Shadow(radius = 12.dp, isUnbuffered = isUnbuffered) },
                                ),
                            )
                        }
                    }
                }
                waitForIdle()
                pixels = onRoot().captureToImage().toPixelMap()
            }
            return pixels
        }
        val buffered = render(isUnbuffered = false)
        val inPlace = render(isUnbuffered = true)
        fun difference(x: Int, y: Int) = abs(buffered[x, y].red - inPlace[x, y].red)
        val edge = (0 until size).maxOf { maxOf(difference(it, size / 2), difference(size / 2, it)) }
        val rim = (0 until size).maxOf { inPlace[it, size / 2].red } - Color.Gray.red
        assertTrue(rim > 0.2f, "the rim is drawn, it adds $rim")
        assertTrue(edge < 0.05f, "a straight edge differs by $edge")
        // The buffered rim is cut by a clip as well, which leaves half covered corner pixels a little fainter.
        val anywhere = (0 until size * size).maxOf { difference(it % size, it / size) }
        val visible = (0 until size * size).count { difference(it % size, it / size) > 0.08f }
        assertTrue(anywhere < 0.15f && visible < 60, "$visible pixels differ, one by $anywhere")
    }

    @Test
    fun `corners are cut the same way by clip paths and by the layer's own outline`() {
        for (style in RoundedCornerStyle.entries) {
            runDesktopComposeUiTest(width = 400, height = 400) {
                val shape = CachedGlassShape(RoundedRectangle(40.dp, style))
                setContent {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .drawBackdrop(
                                    backdrop = emptyAutoBackdrop(),
                                    shape = { shape },
                                    effects = { },
                                    highlight = null,
                                    shadow = null,
                                )
                                // Content is cut as well, not only the glass behind it.
                                .background(Color.White),
                        )
                    }
                }
                waitForIdle()
                val pixels = onRoot().captureToImage().toPixelMap()
                for ((x, y) in listOf(6 to 6, 393 to 6, 6 to 393, 393 to 393)) {
                    assertEquals(0f, pixels[x, y].red, 0.02f, "$style outside the corner at ($x,$y)")
                }
                for ((x, y) in listOf(16 to 16, 383 to 16, 16 to 383, 383 to 383, 200 to 0, 0 to 200, 200 to 200)) {
                    assertEquals(1f, pixels[x, y].red, 0.02f, "$style inside at ($x,$y)")
                }
            }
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

        val sheet = CachedGlassShape(RoundedRectangle(28.dp))
        checkCornerRouting(sheet, sheet.clip())
    }

    @Test
    fun `large menu dismisses transparent corners and passes inside taps to content`() {
        val menu = CachedGlassShape(RoundedRectangle(20.dp))
        val backdrop = emptyAutoBackdrop()
        val plate = Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { menu },
            effects = {},
            highlight = null,
            shadow = null,
        )
        checkCornerRouting(menu, plate)
    }

    private fun checkCornerRouting(mask: CachedGlassShape, plate: Modifier) {
        runDesktopComposeUiTest(width = 250, height = 250) {
            var outsideDismisses = 0
            var insideTaps = 0
            setContent {
                Box(
                    Modifier
                        .size(250.dp)
                        .dismissOnGlassCornerTap(mask, { outsideDismisses++ })
                        .then(plate)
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
