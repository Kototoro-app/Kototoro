package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReusableContentHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.compose.ComposeRipple
import org.skepsun.kototoro.core.ui.compose.ProvideComposeRipple

@OptIn(ExperimentalTestApi::class)
class ComposeRippleRenderTest {

    /** Brightness of a white [indication] on black at a few points, frame by frame, while [script] interacts. */
    private fun record(
        indication: Indication,
        script: Map<Int, List<Interaction>>,
        frames: Int = 40,
    ): List<List<Float>> {
        val result = mutableListOf<List<Float>>()
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            setContent {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color.Black).padding(10.dp)) {
                        Box(Modifier.fillMaxSize().clickable(source, indication) {})
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            repeat(frames) { frame ->
                script[frame]?.forEach(source::tryEmit)
                mainClock.advanceTimeByFrame()
                result += samples()
            }
        }
        return result
    }

    private fun DesktopComposeUiTest.samples(): List<Float> {
        val pixels = onRoot().captureToImage().toPixelMap()
        return listOf(80 to 40, 30 to 30, 140 to 60, 12 to 12, 4 to 4).map { (x, y) -> pixels[x, y].red }
    }

    private fun assertLikeMaterial(name: String, script: Map<Int, List<Interaction>>, visible: Float) {
        val expected = record(ripple(), script)
        val actual = record(ComposeRipple, script)
        assertTrue(expected.maxOf { it.max() } >= visible, "$name: Material shows nothing to compare with")
        expected.zip(actual).forEachIndexed { frame, (material, own) ->
            material.zip(own).forEachIndexed { point, (a, b) ->
                assertEquals(a, b, 0.02f, "$name, frame $frame, point $point")
            }
        }
        assertEquals(0f, actual.last().max(), 0.005f, "$name must end clean")
        assertEquals(0f, actual.maxOf { it.last() }, 0.005f, "$name must stay inside the control")
    }

    @Test
    fun `presses look like Material's`() {
        val press = PressInteraction.Press(Offset(20f, 20f))
        val second = PressInteraction.Press(Offset(120f, 40f))
        assertLikeMaterial(
            "held press",
            mapOf(0 to listOf(press), 20 to listOf(PressInteraction.Release(press))),
            visible = 0.09f,
        )
        assertLikeMaterial(
            "quick tap",
            mapOf(0 to listOf(press), 2 to listOf(PressInteraction.Release(press))),
            visible = 0.09f,
        )
        assertLikeMaterial(
            "cancelled press",
            mapOf(0 to listOf(press), 6 to listOf(PressInteraction.Cancel(press))),
            visible = 0.09f,
        )
        assertLikeMaterial(
            "two taps",
            mapOf(
                0 to listOf(press),
                3 to listOf(PressInteraction.Release(press)),
                6 to listOf(second),
                9 to listOf(PressInteraction.Release(second)),
            ),
            visible = 0.09f,
        )
    }

    @Test
    fun `hover and drag look like Material's`() {
        val hover = HoverInteraction.Enter()
        val drag = DragInteraction.Start()
        assertLikeMaterial(
            "hover",
            mapOf(0 to listOf(hover), 15 to listOf(HoverInteraction.Exit(hover))),
            visible = 0.07f,
        )
        assertLikeMaterial(
            "drag while hovered",
            mapOf(
                0 to listOf(hover),
                5 to listOf(drag),
                15 to listOf(DragInteraction.Stop(drag)),
                25 to listOf(HoverInteraction.Exit(hover)),
            ),
            visible = 0.15f,
        )
    }

    @Test
    fun `focus stays visible until it leaves`() {
        val focus = FocusInteraction.Focus()
        val frames = record(ComposeRipple, mapOf(0 to listOf(focus), 20 to listOf(FocusInteraction.Unfocus(focus))))
        assertEquals(0.10f, frames[15][0], 0.015f)
        assertEquals(0f, frames.last().max(), 0.005f)
    }

    @Test
    fun `a reused item starts clean`() {
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            val control = Modifier.clickable(source, ComposeRipple) {}
            var active by mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        ReusableContentHost(active) { Box(Modifier.fillMaxSize().then(control)) }
                    }
                }
            }
            waitForIdle()
            source.tryEmit(HoverInteraction.Enter())
            source.tryEmit(PressInteraction.Press(Offset(80f, 40f)))
            mainClock.advanceTimeBy(400)
            assertTrue(samples().first() >= 0.15f)
            runOnIdle { active = false }
            waitForIdle()
            runOnIdle { active = true }
            waitForIdle()
            assertEquals(0f, samples().first(), 0.005f)

            // And it still answers to a new press.
            source.tryEmit(PressInteraction.Press(Offset(80f, 40f)))
            mainClock.advanceTimeBy(400)
            assertEquals(0.10f, samples().first(), 0.015f)
        }
    }

    @Test
    fun `a theme hands it to controls that ask for the default`() {
        runDesktopComposeUiTest {
            var inside: Indication? = null
            setContent { MaterialTheme { ProvideComposeRipple { inside = LocalIndication.current } } }
            waitForIdle()
            assertSame(ComposeRipple, inside)
        }
    }
}
