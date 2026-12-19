package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.core.db.DATABASE_VERSION
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import java.nio.file.Files
import java.nio.file.Path

/** Actual independently loaded HTTP source, shared protocol, native image decode, UI and v84 history. */
internal object DesktopReaderProbe {
    @OptIn(ExperimentalTestApi::class)
    fun run(args: Array<String>) {
        val mode = args[0]
        val root = Path.of(args[1])
        val session = runBlocking { DesktopSession.open(root) }
        val controller = DesktopController(session)
        try {
            if (mode != "reader-read") runBlocking { controller.importJar(Path.of(args[6])).join() }
            check(session.startupErrors.isEmpty()) { session.startupErrors.joinToString() }
            val width = when (mode) {
                "reader-read" -> 920
                "reader-adaptive-width-narrow" -> 620
                else -> 1260
            }
            runDesktopComposeUiTest(width = width, height = if (mode == "reader-read") 620 else 850) {
                setContent { DesktopApp(controller) }
                fun settled(allowError: Boolean = false) {
                    waitUntil(timeoutMillis = 15_000) { !controller.state.value.busy }
                    waitForIdle()
                    if (!allowError) check(controller.state.value.error == null) {
                        controller.state.value.error.orEmpty()
                    }
                }
                fun visiblePages(): Int {
                    val viewport = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot
                    return onAllNodesWithTag("reader-page").fetchSemanticsNodes().count { node ->
                        // Clipped off-screen slots report empty bounds.
                        val bounds = node.boundsInRoot
                        bounds.width > 0f && bounds.left >= viewport.left - 1 && bounds.right <= viewport.right + 1
                    }
                }
                fun ready(index: Int, count: Int) {
                    waitUntil(timeoutMillis = 15_000) {
                        !controller.state.value.busy && (controller.state.value.error != null ||
                            (controller.state.value.pageIndex == index && controller.state.value.image != null))
                    }
                    settled()
                    // Neighbouring slots are composed off screen (prefetched and pre-decoded); count what the viewport shows.
                    try { waitUntil(timeoutMillis = 15_000) { visiblePages() == count } } catch (error: Throwable) {
                        println("VIEWPORT " + onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot)
                        onAllNodesWithTag("reader-page").fetchSemanticsNodes().forEach { println("PAGE " + it.boundsInRoot) }
                        throw error
                    }
                }
                fun press(key: Key) {
                    // A click in the viewport is a tap-grid action now (centre toggles the toolbar); just focus it.
                    onNodeWithTag("reader-viewport").requestFocus()
                    onNodeWithTag("reader-surface").performKeyInput { pressKey(key) }
                    settled()
                }
                fun snapshot(name: String) {
                    val bitmap = onRoot().captureToImage()
                    val file = Files.createDirectories(Path.of(args[3])).resolve("$mode-$name.png")
                    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
                        image.encodeToData()?.use { Files.write(file, it.bytes) }
                    }
                }
                waitUntil(timeoutMillis = 15_000) { controller.state.value.sources.size == 1 }
                settled()
                if (mode == "reader-read") {
                    check(controller.state.value.readerSettings ==
                        DesktopReaderSettings(DesktopReaderMode.DOUBLE, true))
                }
                onNodeWithTag("source:MIHON_9007199254740995").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.items.size == 1 }
                settled()
                val content = controller.state.value.items.single()
                onNodeWithTag("content:${content.id}").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.screen == DesktopScreen.DETAILS }
                settled()
                val chapters = requireNotNull(controller.state.value.content?.chapters)
                check(chapters.size == 2)
                if (mode.startsWith("reader-adaptive-width-")) {
                    val settings = controller.state.value.readerSettings.copy(
                        mode = DesktopReaderMode.CONTINUOUS, readerModeDetection = false,
                    )
                    runBlocking { controller.readerSettings(settings).join() }
                    onNodeWithTag("preview-read").performClick()
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.readerScrollReady }
                    settled()
                    val viewport = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot
                    val available = viewport.width - with(density) { 16.dp.roundToPx() }
                    val cap = with(density) { AUTO_WEBTOON_MAX_WIDTH_DP.dp.roundToPx() }
                    if (mode.endsWith("wide")) check(available > cap) else check(available < cap)
                    fun verifyStrip(expectedWidth: Float) {
                        val strip = onNodeWithTag("reader-scroll-list").fetchSemanticsNode().boundsInRoot
                        val expectedLeft = viewport.left + (available - expectedWidth) / 2f
                        check(kotlin.math.abs(strip.width - expectedWidth) <= 2f) { "Width: $strip vs $expectedWidth" }
                        check(kotlin.math.abs(strip.left - expectedLeft) <= 2f) { "Position: $strip vs $expectedLeft" }
                    }
                    verifyStrip(minOf(available, cap.toFloat()))
                    snapshot("auto")
                    runBlocking { controller.readerSettings(settings.copy(webtoonWidthPercent = 100)).join() }
                    settled()
                    verifyStrip(available)
                    return@runDesktopComposeUiTest
                }
                if (mode == "reader-scrub" || mode == "reader-strip-scrub") {
                    val strip = mode == "reader-strip-scrub"
                    val chapter = chapters.first()
                    val settings = controller.state.value.readerSettings.copy(
                        mode = if (strip) DesktopReaderMode.CONTINUOUS else DesktopReaderMode.SINGLE,
                        readerModeDetection = false, liveSeek = true,
                    )
                    runBlocking {
                        controller.readerSettings(settings).join()
                        controller.downloadChapter(chapter).join()
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        session.downloadStore.find(content.id, chapter)?.isComplete == true
                    }
                    System.setProperty("fixture.reader.offline", "true")
                    onNodeWithTag("preview-read").performClick()
                    if (strip) {
                        waitUntil(timeoutMillis = 15_000) {
                            controller.state.value.readerScrollReady &&
                                runBlocking { session.library.progress(content.id) }?.page == 0
                        }
                    } else ready(0, 1)
                    val initial = checkNotNull(runBlocking { session.library.progress(content.id) })
                    val last = controller.state.value.pages.lastIndex
                    check(last > 1)
                    check(session.downloadStore.hasOfflinePages(content.id, chapter, controller.state.value.pages))
                    if (strip) {
                        runBlocking { controller.seekPage(last, chapter.id, live = true).join() }
                        waitUntil(timeoutMillis = 15_000) {
                            controller.state.value.readerScrollReady && controller.state.value.pageIndex == last
                        }
                        // Hold at the end longer than the normal scroll-history debounce.
                        Thread.sleep(350)
                        val during = checkNotNull(runBlocking { session.library.progress(content.id) })
                        check(during.page == initial.page && during.percent == initial.percent &&
                            during.furthestChapterId == initial.furthestChapterId) {
                            "Strip preview changed saved progress: before=$initial after=$during"
                        }
                        val previewNavigation = controller.state.value.readerNavigation
                        runBlocking { controller.seekPage(0, chapter.id, live = false).join() }
                        controller.continuousProgress(chapter.id, previewNavigation, last, 0f, last, true)
                        waitUntil(timeoutMillis = 15_000) {
                            controller.state.value.readerScrollReady && controller.state.value.pageIndex == 0
                        }
                        Thread.sleep(350)
                        val returned = checkNotNull(runBlocking { session.library.progress(content.id) })
                        check(returned.page == initial.page && returned.percent == initial.percent &&
                            returned.furthestChapterId == initial.furthestChapterId)
                        runBlocking { controller.seekPage(last, chapter.id, live = false).join() }
                        waitUntil(timeoutMillis = 15_000) {
                            controller.state.value.readerScrollReady && controller.state.value.pageIndex == last &&
                                runBlocking { session.library.progress(content.id) }?.percent != initial.percent
                        }
                        return@runDesktopComposeUiTest
                    }
                    val slider = onNodeWithTag("reader-page-slider").assertIsDisplayed()
                    slider.performTouchInput { down(centerLeft + Offset(1f, 0f)); moveTo(centerRight - Offset(1f, 0f)) }
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.pageIndex == last }
                    check(runBlocking { session.library.progress(content.id) } == initial) {
                        "Dragging to the last page changed saved progress before release"
                    }
                    slider.performTouchInput { moveTo(centerLeft + Offset(1f, 0f)) }
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.pageIndex == 0 }
                    slider.performTouchInput { up() }
                    settled()
                    val returned = checkNotNull(runBlocking { session.library.progress(content.id) })
                    check(returned.page == initial.page && returned.percent == initial.percent &&
                        returned.furthestChapterId == initial.furthestChapterId) {
                        "Returning to the first page retained completion from the preview"
                    }
                    slider.performTouchInput { down(centerRight - Offset(1f, 0f)) }
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.pageIndex == last }
                    check(runBlocking { session.library.progress(content.id) }?.page == 0)
                    slider.performTouchInput { up() }
                    waitUntil(timeoutMillis = 15_000) {
                        runBlocking { session.library.progress(content.id) }?.page == last
                    }
                    return@runDesktopComposeUiTest
                }
                if (mode == "reader-read") System.setProperty("fixture.reader.offline", "true")
                // Page 3 (index 14) fails from the start: the reader prefetches it in the background as soon as the chapter
                // opens, and a failed prefetch must leave the turn to page 3 to report the error.
                else System.setProperty("fixture.reader.failure.index", "14")
                onNodeWithTag("preview-read").performClick()
                if (mode == "reader-read") {
                    ready(3, 2)
                    check(System.getProperty("fixture.reader.requests", "0") == "0") { "Offline spread requested an image" }
                    check(controller.state.value.chapter?.id == chapters[0].id)
                    assertReaderProgress("4–5 / 5")
                    val progress = runBlocking { session.library.progress(content.id) }!!
                    check(progress.page == 3 && progress.percent == .5f)
                    val viewport = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot
                    val left = onNodeWithContentDescription("第 5 页").fetchSemanticsNode().boundsInRoot
                    val right = onNodeWithContentDescription("第 4 页").fetchSemanticsNode().boundsInRoot
                    check(left.left < right.left)
                    for (bounds in listOf(left, right)) {
                        check(bounds.left >= viewport.left - 1 && bounds.right <= viewport.right + 1)
                        check(bounds.top >= viewport.top - 1 && bounds.bottom <= viewport.bottom + 1)
                    }
                    snapshot("restored")
                } else {
                    ready(0, 1)
                    press(Key.DirectionRight)
                    ready(1, 1)
                    val beforeFailure = controller.state.value.image
                    val progress = runBlocking { session.library.progress(content.id) }!!
                    onNodeWithTag("reader-surface").performKeyInput { pressKey(Key.DirectionRight) }
                    waitUntil(timeoutMillis = 15_000) {
                        controller.state.value.error != null && !controller.state.value.busy
                    }
                    settled(allowError = true)
                    check(controller.state.value.pageIndex == 1 && controller.state.value.image == beforeFailure)
                    check(runBlocking { session.library.progress(content.id) } == progress)
                    System.clearProperty("fixture.reader.failure.index")
                    press(Key.DirectionRight)
                    ready(2, 1)
                    val count = System.getProperty("fixture.reader.requests")
                    press(Key.MoveHome)
                    ready(0, 1)
                    check(System.getProperty("fixture.reader.requests") == count) { "Cached page was fetched again" }
                    readerDoublePages()
                    waitUntil(timeoutMillis = 15_000) {
                        !controller.state.value.busy &&
                            controller.state.value.readerSettings.mode == DesktopReaderMode.DOUBLE
                    }
                    ready(0, 2)
                    assertReaderProgress("1–2 / 5")
                    val first = onNodeWithContentDescription("第 1 页").fetchSemanticsNode().boundsInRoot
                    val second = onNodeWithContentDescription("第 2 页").fetchSemanticsNode().boundsInRoot
                    check(first.left < second.left)
                    snapshot("ltr")
                    readerMode("right_to_left")
                    waitUntil(timeoutMillis = 15_000) {
                        !controller.state.value.busy && controller.state.value.readerSettings.rightToLeft
                    }
                    ready(0, 2)
                    check(onNodeWithContentDescription("第 1 页").fetchSemanticsNode().boundsInRoot.left >
                        onNodeWithContentDescription("第 2 页").fetchSemanticsNode().boundsInRoot.left)
                    snapshot("rtl")
                    press(Key.DirectionLeft)
                    ready(2, 1)
                    check(controller.state.value.readerImages[controller.state.value.pages[2].id]?.width == 900)
                    snapshot("wide")
                    press(Key.PageDown)
                    ready(3, 2)
                    assertReaderProgress("4–5 / 5")
                    check(runBlocking { session.library.progress(content.id) }?.percent == .5f)
                    onNodeWithTag("reader-surface").performKeyInput {
                        keyDown(Key.ShiftLeft); pressKey(Key.Spacebar); keyUp(Key.ShiftLeft)
                    }
                    ready(2, 1)
                    press(Key.Spacebar)
                    ready(3, 2)
                    val beforeModified = runBlocking { session.library.progress(content.id) }
                    onNodeWithTag("reader-surface").performKeyInput {
                        keyDown(Key.CtrlLeft); pressKey(Key.DirectionRight); keyUp(Key.CtrlLeft)
                    }
                    settled()
                    check(runBlocking { session.library.progress(content.id) } == beforeModified)
                    // As on Android, a turn past the last spread reads on into the next chapter and a turn back
                    // from its start returns to this chapter's last spread.
                    press(Key.PageDown)
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.chapter?.id == chapters[1].id }
                    ready(0, 2)
                    press(Key.PageUp)
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.chapter?.id == chapters[0].id }
                    ready(3, 2)
                    press(Key.PageUp)
                    ready(2, 1)
                    press(Key.MoveHome)
                    ready(0, 2)
                    press(Key.PageUp)
                    ready(0, 2)
                    press(Key.Escape)
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.screen == DesktopScreen.DETAILS }
                    check(controller.state.value.screen == DesktopScreen.DETAILS)
                    onNodeWithTag("preview-read").performClick()
                    ready(0, 2)
                    onNodeWithTag("reader-next-chapter").performClick()
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.chapter?.id == chapters[1].id }
                    ready(0, 2)
                    onNodeWithTag("reader-next-chapter").assertIsNotEnabled()
                    check(runBlocking { session.library.progress(content.id) }?.percent == 1f)
                    onNodeWithTag("reader-previous-chapter").performClick()
                    waitUntil(timeoutMillis = 15_000) { controller.state.value.chapter?.id == chapters[0].id }
                    ready(0, 2)
                    press(Key.DirectionLeft)
                    ready(2, 1)
                    press(Key.MoveEnd)
                    ready(3, 2)
                    val beforeReload = System.getProperty("fixture.reader.requests").toInt()
                    readerReload()
                    waitUntil(timeoutMillis = 15_000) {
                        !controller.state.value.busy &&
                            System.getProperty("fixture.reader.requests").toInt() == beforeReload + 2
                    }
                    ready(3, 2)
                    check(System.getProperty("fixture.reader.requests").toInt() == beforeReload + 2)
                    snapshot("last-spread")
                }
            }
        } catch (error: Throwable) {
            val state = controller.state.value
            System.err.println("READER_FAILURE screen=${state.screen} page=${state.pageIndex} busy=${state.busy} " +
                "error=${state.error} chapter=${state.chapter?.id} images=${state.readerImages.size} " +
                "requests=${System.getProperty("fixture.reader.requests")}")
            throw error
        } finally { runBlocking { controller.shutdown() } }
        runBlocking { DesktopRuntime.open(root).use { check(it.storageInfo().schemaVersion == DATABASE_VERSION) } }
        println("DESKTOP_UI_OK=$mode")
        println("NETWORK_REQUESTS=0")
    }
}
