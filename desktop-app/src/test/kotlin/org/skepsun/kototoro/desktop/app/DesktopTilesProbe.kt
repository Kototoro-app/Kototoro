package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.skepsun.kototoro.reader.core.ZoomMode
import java.nio.file.Files
import java.nio.file.Path

/** Actual native extension, 24k-pixel page, both renderers and region pixel evidence. */
internal object DesktopTilesProbe {
    @OptIn(ExperimentalTestApi::class)
    fun run(args: Array<String>) {
        System.setProperty("fixture.reader.tall", "true")
        val session = runBlocking { DesktopSession.open(Path.of(args[1])) }
        val controller = DesktopController(session)
        try {
            runBlocking { controller.importJar(Path.of(args[6])).join() }
            runDesktopComposeUiTest(width = 1260, height = 850) {
                setContent { DesktopApp(controller) }
                fun tiles() {
                    waitUntil(timeoutMillis = 15_000) { !controller.state.value.busy && controller.state.value.readerLoading.isEmpty() &&
                        onAllNodes(hasTestTag("reader-tile:0:0")).fetchSemanticsNodes().isNotEmpty() }
                }
                fun snapshot(name: String) {
                    val bitmap = onRoot().captureToImage()
                    Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image -> image.encodeToData()?.use {
                        Files.write(Path.of(args[3]).resolve("reader-tiles-$name.png"), it.bytes)
                    } }
                }
                fun bluePixels() {
                    // Inspect tile seams without the shared title, gradients and progress dock over them.
                    readerKey(androidx.compose.ui.input.key.Key.H)
                    waitUntil(timeoutMillis = 15_000) {
                        val viewport = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot
                        onRoot().captureToImage().asSkiaBitmap().use { pixels ->
                            ((viewport.top + 20).toInt() until (viewport.bottom - 20).toInt()).all { y ->
                                val color = java.awt.Color(pixels.getColor(viewport.center.x.toInt(), y), true)
                                color.blue > color.red + 40 && color.blue > color.green + 20
                            }
                        }
                    }
                    readerKey(androidx.compose.ui.input.key.Key.H)
                }
                waitUntil(timeoutMillis = 15_000) { controller.state.value.sources.size == 1 }
                onNodeWithTag("source:MIHON_9007199254740995").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.items.size == 1 && !controller.state.value.busy }
                val content = controller.state.value.items.single()
                onNodeWithTag("content:${content.id}").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.screen == DesktopScreen.DETAILS && !controller.state.value.busy }
                onNodeWithTag("preview-read").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.image != null && !controller.state.value.busy }
                runBlocking { controller.readerSettings(DesktopReaderSettings(fitMode = ZoomMode.FIT_WIDTH)).join() }
                tiles()
                check(controller.state.value.readerImages.getValue(controller.state.value.pages[0].id).height == 24000)
                snapshot("paged-top")
                // Neighbouring pages prefetch in the background; count requests once that settled.
                waitUntil(timeoutMillis = 15_000) { !controller.isPrefetching }
                val requests = System.getProperty("fixture.reader.requests")
                val loadedPaged = controller.state.value.readerImages.keys
                val history = runBlocking { session.library.progress(content.id) }
                // The immersive reader is wider. Reach the authored blue middle in source coordinates,
                // rather than depending on the former sidebar's fixed viewport width.
                val viewportWidth = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot.width
                val sourceWidth = controller.state.value.readerImages.getValue(controller.state.value.pages[0].id).width
                onNodeWithTag("reader-viewport").performMouseInput {
                    moveTo(center); scroll(viewportWidth * 12000f / sourceWidth / 48f)
                }
                waitUntil(timeoutMillis = 15_000) { onAllNodes(hasTestTag("reader-tile:0:0")).fetchSemanticsNodes().isEmpty() }
                waitForIdle()
                check(System.getProperty("fixture.reader.requests") == requests)
                check(runBlocking { session.library.progress(content.id) } == history)
                bluePixels()
                snapshot("paged-middle")
                runBlocking { controller.readerSettings(DesktopReaderSettings(DesktopReaderMode.CONTINUOUS)).join() }
                tiles()
                val image = controller.state.value.readerImages.getValue(controller.state.value.pages[0].id)
                val width = onNodeWithTag("reader-page:${controller.state.value.pages[0].id}")
                    .fetchSemanticsNode().boundsInRoot.width
                val target = width * 12180f / image.width
                onNodeWithTag("reader-scroll-list").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, target) }
                waitUntil(timeoutMillis = 15_000) { controller.state.value.readerScroll > target - 20 && controller.state.value.readerScrollReady }
                waitUntil(timeoutMillis = 15_000) { onAllNodes(hasTestTag("reader-tile:23:0")).fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                check(controller.state.value.pageIndex == 0)
                // Continuous mode prefetches its own lookahead; the tall page itself is never fetched again.
                waitUntil(timeoutMillis = 15_000) { !controller.isPrefetching }
                check(System.getProperty("fixture.reader.requests").toInt() - requests.toInt() ==
                    (controller.state.value.readerImages.keys - loadedPaged).size) { "Cached page was fetched again" }
                bluePixels()
                snapshot("continuous-middle")
                val viewport = onNodeWithTag("reader-viewport").fetchSemanticsNode().boundsInRoot
                val pixels = onRoot().captureToImage().asSkiaBitmap()
                val color = java.awt.Color(pixels.getColor(viewport.center.x.toInt(), viewport.center.y.toInt()), true)
                check(color.blue > color.red + 40 && color.blue > color.green + 20) { "Middle tile pixels are incorrect: $color" }
                // Issue #1272: the next screen of the page is decoded before the reader scrolls to it, so its tiles are
                // drawn in the frame they enter the viewport instead of leaving it blank while they decode.
                fun tilesAt(ahead: Float): List<DesktopTileRequest> {
                    val state = controller.state.value
                    val extent = width * image.height / image.width
                    val page = onNodeWithTag("reader-page:${state.pages[0].id}").fetchSemanticsNode().positionInRoot.y
                    val top = viewport.top - page + ahead
                    return desktopTiles(image, org.skepsun.kototoro.reader.core.VisibleNode(
                        org.skepsun.kototoro.reader.core.PageId(state.pages[0].id),
                        org.skepsun.kototoro.reader.core.FloatRect(0f, 0f, width, extent),
                        org.skepsun.kototoro.reader.core.FloatRect(0f, top, width, top + viewport.height)))
                }
                val step = viewport.height * .9f
                repeat(4) { index ->
                    // Nothing scrolls here: only the lookahead can decode the tiles below the viewport.
                    val next = tilesAt(step)
                    check((next - tilesAt(0f).toSet()).isNotEmpty()) { "Step $index does not reach a new tile" }
                    waitUntil("step $index decodes the next screen", 15_000) {
                        next.all { DesktopTileCache.shared.peek(it) != null }
                    }
                    onNodeWithTag("reader-scroll-list").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, step) }
                    waitForIdle()
                    tilesAt(0f).forEach { onNodeWithTag("reader-tile:${it.spec.key.row}:${it.spec.key.col}").assertExists() }
                }
            }
        } finally {
            runBlocking { controller.shutdown() }
            System.clearProperty("fixture.reader.tall")
        }
        println("DESKTOP_UI_OK=reader-tiles")
        println("NETWORK_REQUESTS=0")
    }
}
