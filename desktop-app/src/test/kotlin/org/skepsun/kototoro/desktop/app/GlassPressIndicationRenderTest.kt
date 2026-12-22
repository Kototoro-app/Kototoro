package org.skepsun.kototoro.desktop.app

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReusableContentHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.glass.GlassPressIndication
import org.skepsun.kototoro.core.ui.glass.GlassPressOverlayAlpha
import org.skepsun.kototoro.core.ui.topbar.SourceResultsTopBar
import org.skepsun.kototoro.reader.ui.compose.design.LocalReaderChromeControlIndication
import org.skepsun.kototoro.reader.ui.compose.design.LocalReaderChromeSurfaces
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterTitleChip
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChromeSurfaces

@OptIn(ExperimentalTestApi::class)
class GlassPressIndicationRenderTest {

    @Test
    fun `cancel clears a held press on the next frame`() {
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            setContent {
                Box(Modifier.fillMaxSize().background(Color.Black).clickable(
                    interactionSource = source,
                    indication = GlassPressIndication(Color.White),
                ) {})
            }
            waitForIdle()
            mainClock.autoAdvance = false
            val press = PressInteraction.Press(Offset(80f, 40f))
            source.tryEmit(press)
            mainClock.advanceTimeBy(160)
            assertTrue(onRoot().captureToImage().toPixelMap()[80, 40].red >= 0.12f)
            source.tryEmit(PressInteraction.Cancel(press))
            mainClock.advanceTimeByFrame()
            assertEquals(0f, onRoot().captureToImage().toPixelMap()[80, 40].red, 0.005f)
        }
    }

    @Test
    fun `enter activates a focused TV control once and release fades out`() {
        runDesktopComposeUiTest(width = 160, height = 80) {
            var clicks = 0
            setContent {
                val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
                CompositionLocalProvider(LocalUiPresentationConfig provides tv) {
                    Box(
                        Modifier.fillMaxSize().background(Color.Black).testTag("control")
                            .tvFocusable(shape = CircleShape, addFocusTarget = false)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = GlassPressIndication(Color.White),
                            ) { clicks++ },
                    )
                }
            }
            val control = onNodeWithTag("control")
            control.requestFocus()
            control.assertIsFocused()
            waitForIdle()
            mainClock.autoAdvance = false
            control.performKeyInput { keyDown(Key.Enter) }
            mainClock.advanceTimeBy(160)
            assertTrue(onRoot().captureToImage().toPixelMap()[80, 40].red >= 0.12f)
            control.performKeyInput { keyUp(Key.Enter) }
            mainClock.advanceTimeByFrame()
            assertTrue(onRoot().captureToImage().toPixelMap()[80, 40].red > 0f)
            mainClock.advanceTimeBy(300)
            assertEquals(0f, onRoot().captureToImage().toPixelMap()[80, 40].red, 0.005f)
            assertEquals(1, clicks)
        }
    }

    @Test
    fun `top bar fades overlapping capsule content as a group`() {
        runDesktopComposeUiTest(width = 320, height = 56) {
            setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    SourceResultsTopBar(
                        title = "", onBack = {}, backIcon = {}, backLabel = "Back",
                        actions = emptyList(), moreIcon = ColorPainter(Color.White), moreLabel = "More",
                        surface = { modifier, content -> Box(modifier, content = content) },
                        menuHost = { _, _, _, _ -> },
                        chromeAlpha = 0.5f,
                        capsuleLeading = {
                            Box(Modifier.size(40.dp).background(Color.Red)) {
                                Box(Modifier.fillMaxSize().background(Color.White))
                            }
                        },
                    )
                }
            }
            waitForIdle()
            val pixel = onRoot().captureToImage().toPixelMap()[298, 28]
            assertEquals(0.5f, pixel.green, 0.01f)
            assertEquals(pixel.green, pixel.red, 0.01f)
        }
    }

    @Test
    fun `inner clickable and shaped GlassPressIndication stay clipped inside capsule corners`() {
        // Inner clickable inside Surface(CircleShape) (mirrors PinnedRowPill / SourceChip / TopBar)
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Surface(Modifier.fillMaxSize(), shape = CircleShape, color = Color.Black) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = source,
                                    indication = GlassPressIndication(Color.White),
                                ) {},
                        )
                    }
                }
            }
            waitForIdle()
            source.tryEmit(PressInteraction.Press(Offset(80f, 40f)))
            mainClock.advanceTimeBy(160)
            val pixels = onRoot().captureToImage().toPixelMap()
            assertEquals(0f, pixels[2, 2].red, 0.005f, "Inner clickable must not spill into outer corner")
            assertEquals(GlassPressOverlayAlpha, pixels[80, 40].red, 0.015f, "Center should reach pressed alpha")
        }

        // Outer clickable with explicit shape parameter (mirrors InlineCompactTopBarTabsRail)
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            setContent {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable(
                            interactionSource = source,
                            indication = GlassPressIndication(Color.White, shape = CircleShape),
                        ) {},
                )
            }
            waitForIdle()
            source.tryEmit(PressInteraction.Press(Offset(80f, 40f)))
            mainClock.advanceTimeBy(160)
            val pixels = onRoot().captureToImage().toPixelMap()
            assertEquals(0f, pixels[2, 2].red, 0.005f, "Shaped indication must not spill outside corner")
            assertEquals(GlassPressOverlayAlpha, pixels[80, 40].red, 0.015f, "Center should reach pressed alpha")
        }
    }

    @Test
    fun `same-frame tap and quick LazyRow tap produce visible press feedback`() {
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            setContent {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable(
                            interactionSource = source,
                            indication = GlassPressIndication(Color.White),
                        ) {},
                )
            }
            waitForIdle()
            mainClock.autoAdvance = false
            val press = PressInteraction.Press(Offset(80f, 40f))
            source.tryEmit(press)
            source.tryEmit(PressInteraction.Release(press))
            val peak = (1..24).maxOf {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage().toPixelMap()[80, 40].red
            }
            assertTrue(peak >= 0.12f, "Quick tap should visibly peak near 0.14f, observed $peak")
            // Settles cleanly back to 0f after release fade-out
            mainClock.advanceTimeBy(300)
            assertEquals(0f, onRoot().captureToImage().toPixelMap()[80, 40].red, 0.005f)
        }

        // Quick 32 ms tap inside LazyRow
        runDesktopComposeUiTest(width = 200, height = 100) {
            var clicks = 0
            setContent {
                LazyRow(Modifier.fillMaxSize().background(Color.Black)) {
                    items(10) {
                        Box(
                            Modifier
                                .size(100.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = GlassPressIndication(Color.White),
                                ) { clicks++ },
                        )
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            onRoot().performTouchInput {
                down(Offset(50f, 45f))
                advanceEventTime(32L)
                up()
            }
            val peak = (1..24).maxOf {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage().toPixelMap()[50, 45].red
            }
            assertEquals(1, clicks)
            assertTrue(peak >= 0.12f, "LazyRow 32 ms tap should peak visibly, observed $peak")
        }
    }

    @Test
    fun `reattached node inside ReusableContentHost resets leftover press tint cleanly`() {
        runDesktopComposeUiTest(width = 160, height = 80) {
            val source = MutableInteractionSource()
            val control = Modifier.clickable(
                interactionSource = source,
                indication = GlassPressIndication(Color.White),
            ) {}
            var active by mutableStateOf(true)
            setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    ReusableContentHost(active) {
                        Box(Modifier.fillMaxSize().then(control))
                    }
                }
            }
            waitForIdle()
            val press = PressInteraction.Press(Offset(80f, 40f))
            source.tryEmit(press)
            mainClock.advanceTimeBy(160)
            assertEquals(GlassPressOverlayAlpha, onRoot().captureToImage().toPixelMap()[80, 40].red, 0.015f)

            runOnIdle { active = false }
            waitForIdle()
            source.tryEmit(PressInteraction.Cancel(press))
            mainClock.advanceTimeBy(300)

            runOnIdle { active = true }
            waitForIdle()
            assertEquals(
                0f,
                onRoot().captureToImage().toPixelMap()[80, 40].red,
                0.005f,
                "Recycled node must not stay tinted after reattach",
            )
        }
    }

    @Test
    fun `ReaderChapterTitleChip honors LocalReaderChromeControlIndication independent of Android surface host`() {
        var defaultIndicationCreates = 0
        val spyDefaultIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                defaultIndicationCreates++
                return object : Modifier.Node(), DrawModifierNode {
                    override fun ContentDrawScope.draw() = drawContent()
                }
            }

            override fun equals(other: Any?): Boolean = this === other
            override fun hashCode(): Int = System.identityHashCode(this)
        }
        val fakeAndroidSurfaceHost = object : ReaderChromeSurfaces {
            @androidx.compose.runtime.Composable
            override fun Pill(
                shape: androidx.compose.ui.graphics.Shape,
                modifier: Modifier,
                content: @androidx.compose.runtime.Composable () -> Unit,
            ) {
                Surface(shape = shape, modifier = modifier) { content() }
            }

            @androidx.compose.runtime.Composable
            override fun Dock(
                shape: androidx.compose.ui.graphics.Shape,
                modifier: Modifier,
                content: @androidx.compose.runtime.Composable () -> Unit,
            ) {
                Surface(shape = shape, modifier = modifier) { content() }
            }
        }

        // Case 1: Android host present, Material/E-Ink style returns LocalIndication.current
        runDesktopComposeUiTest(width = 240, height = 80) {
            setContent {
                DesktopTheme(DesktopAppearance.DARK) {
                    CompositionLocalProvider(
                        LocalIndication provides spyDefaultIndication,
                        LocalReaderChromeSurfaces provides fakeAndroidSurfaceHost,
                        LocalReaderChromeControlIndication provides { LocalIndication.current },
                    ) {
                        ReaderChapterTitleChip(title = "Title", subtitle = "Ch 1", onClick = {})
                    }
                }
            }
            waitForIdle()
            onNodeWithTag("reader-chapters").assertExists()
            assertEquals(1, defaultIndicationCreates, "Material/E-Ink reader chip must keep LocalIndication")
        }

        // Case 2: Android host present, live iOS glass returns null (defers to glass surface)
        defaultIndicationCreates = 0
        runDesktopComposeUiTest(width = 240, height = 80) {
            setContent {
                DesktopTheme(DesktopAppearance.DARK) {
                    CompositionLocalProvider(
                        LocalIndication provides spyDefaultIndication,
                        LocalReaderChromeSurfaces provides fakeAndroidSurfaceHost,
                        LocalReaderChromeControlIndication provides { null },
                    ) {
                        ReaderChapterTitleChip(title = "Title", subtitle = "Ch 1", onClick = {})
                    }
                }
            }
            waitForIdle()
            onNodeWithTag("reader-chapters").assertExists()
            assertEquals(0, defaultIndicationCreates, "Live glass reader chip must defer indication")
        }
    }
}
