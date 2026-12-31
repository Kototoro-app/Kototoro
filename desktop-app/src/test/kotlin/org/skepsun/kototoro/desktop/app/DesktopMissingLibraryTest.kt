package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import java.nio.file.Files
import java.nio.file.Path

@OptIn(ExperimentalTestApi::class)
class DesktopMissingLibraryTest {
    @Test
    fun `Russian narrow fallback keeps Back visible and supports keyboard and mouse`() {
        val original = DesktopStrings.currentTag
        try {
            DesktopStrings.select("ru")
            runDesktopComposeUiTest(width = 375, height = 260) {
                var backCount = 0
                var externalCount = 0
                setContent { DesktopTheme {
                    MissingLibraryPanel("/home/example/.local/share/kototoro/mpv", true, null, {}, {}, {},
                        { externalCount++ }, { backCount++ })
                } }
                val back = onNodeWithTag("video-missing-back")
                back.assertIsDisplayed().assertIsFocused()
                back.performKeyInput { pressKey(Key.Escape); pressKey(Key.Backspace); keyDown(Key.AltLeft)
                    pressKey(Key.DirectionLeft); keyUp(Key.AltLeft) }
                runOnIdle { assertEquals(3, backCount) }
                val external = onNodeWithTag("video-play-external")
                external.performScrollTo().assertIsDisplayed()
                // No 4-line tall pill; the action wraps as a whole instead of sharing the row's leftover pixels.
                assertTrue(external.fetchSemanticsNode().boundsInRoot.height < 72f)
                external.performClick()
                back.assertIsDisplayed().performClick()
                runOnIdle { assertEquals(4, backCount); assertEquals(1, externalCount) }
                val path = Files.createDirectories(Path.of("build/reports/desktop-smoke")).resolve("missing-mpv-ru.png")
                Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).use { image ->
                    image.encodeToData()?.use { Files.write(path, it.bytes) }
                }
            }
        } finally { DesktopStrings.select(original) }
    }

    @Test
    fun `failed automatic launch is reported once and does not trap or leave the screen`() {
        val source = SourceRef("test", "en", "VIDEO")
        val chapter = SourceChapter(1, "Episode 1", 1f, 1, "/ep1", null, 0, null, source)
        val video = DesktopVideo(chapter, listOf(SourcePage(1, "https://example.invalid/video", null, source)))
        var attempts = 0
        var backs = 0
        runDesktopComposeUiTest {
            setContent { DesktopTheme {
                MissingLibrary(video, DesktopAppState(videoSettings = DesktopVideoSettings(autoExternalMpvOnMissingLibrary = true)),
                    Path.of("."), {}, { backs++ }, { Path.of("/mpv") }, { attempts++; throw java.io.IOException("fixture error") })
            } }
            onNodeWithText("fixture error", substring = true).assertExists()
            runOnIdle { assertEquals(1, attempts); assertEquals(0, backs) }
            onNodeWithTag("video-missing-back").performClick()
            runOnIdle { assertEquals(1, backs) }
        }
    }

    @Test
    fun `automatic handoff requires opt-in, an executable and an unmanaged stream`() {
        val source = SourceRef("test", "en", "VIDEO")
        val chapter = SourceChapter(1, "Episode 1", 1f, 1, "/ep1", null, 0, null, source)
        val video = DesktopVideo(chapter, listOf(SourcePage(1, "https://example.invalid/video", null, source)), startSeconds = 7.0)
        val executable = Path.of("/usr/bin/mpv")
        for ((enabled, installed, managed) in listOf(Triple(false, true, false), Triple(true, false, false),
            Triple(true, true, true), Triple(true, true, false))) {
            val candidate = if (managed) video.copy(streams = listOf(video.stream.copy(playbackLeaseId = "private"))) else video
            val calls = mutableListOf<List<String>>()
            var backs = 0
            runDesktopComposeUiTest {
                setContent { DesktopTheme {
                    MissingLibrary(candidate, DesktopAppState(videoSettings = DesktopVideoSettings(autoExternalMpvOnMissingLibrary = enabled)),
                        Path.of("."), {}, { backs++ }, { executable.takeIf { installed } }, { calls.add(it) })
                } }
                waitForIdle()
                if (enabled && installed && !managed) {
                    assertEquals(1, backs)
                    assertEquals(executable.toString(), calls.single().first())
                    assertEquals(listOf("--", video.stream.url), calls.single().takeLast(2))
                    assertTrue("--start=7" in calls.single())
                } else {
                    assertTrue(calls.isEmpty()); assertEquals(0, backs)
                    onNodeWithTag("video-missing-back").assertIsDisplayed()
                    if (managed || !installed) onNodeWithTag("video-play-external").assertDoesNotExist()
                }
            }
        }
    }
}
