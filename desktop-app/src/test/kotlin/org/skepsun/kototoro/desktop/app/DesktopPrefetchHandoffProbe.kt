package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import java.nio.file.Path

/**
 * Issue #1272: the reader gets to the next page while that page is still downloading in the background. The download
 * has to go on; the strip used to cancel it as soon as the page became visible and request the image again.
 */
internal object DesktopPrefetchHandoffProbe {
    @OptIn(ExperimentalTestApi::class)
    fun run(args: Array<String>) {
        val mode = args[0]
        val continuous = mode == "reader-prefetch-handoff-continuous"
        val session = runBlocking { DesktopSession.open(Path.of(args[1])) }
        val controller = DesktopController(session)
        // The fixture numbers its five pages from 12; page 2 is index 13.
        fun requests() = System.getProperty("fixture.reader.requests.13", "0").toInt()
        try {
            runBlocking { controller.importJar(Path.of(args[6])).join() }
            check(session.startupErrors.isEmpty())
            runDesktopComposeUiTest(width = 920, height = 620) {
                setContent { DesktopApp(controller) }
                waitUntil(timeoutMillis = 15_000) { controller.state.value.sources.size == 1 }
                onNodeWithTag("source:MIHON_9007199254740995").performClick()
                waitUntil(timeoutMillis = 15_000) { controller.state.value.items.size == 1 && !controller.state.value.busy }
                waitForIdle()
                onNodeWithTag("content:${controller.state.value.items.single().id}").performClick()
                waitUntil(timeoutMillis = 15_000) {
                    controller.state.value.screen == DesktopScreen.DETAILS && !controller.state.value.busy
                }
                runBlocking { controller.readerSettings(DesktopReaderSettings(readerModeDetection = false,
                    mode = if (continuous) DesktopReaderMode.CONTINUOUS else DesktopReaderMode.SINGLE)).join() }
                System.setProperty("fixture.reader.delay.index", "13")
                onNodeWithTag("preview-read").performClick()
                waitUntil(timeoutMillis = 15_000) {
                    controller.state.value.screen == DesktopScreen.READER && !controller.state.value.busy && requests() == 1
                }
                waitForIdle()
                if (continuous) {
                    onNodeWithTag("reader-scroll-list").performScrollToIndex(1)
                    val page = controller.state.value.pages[1].id
                    waitUntil(timeoutMillis = 15_000) { page in controller.state.value.readerLoading }
                } else controller.page(1)
                // Long enough for a cancelled download to be asked for again.
                val end = System.currentTimeMillis() + 1_500
                while (System.currentTimeMillis() < end) { waitForIdle(); Thread.sleep(50) }
                System.clearProperty("fixture.reader.delay.index")
                waitUntil(timeoutMillis = 15_000) {
                    controller.state.value.pages[1].id in controller.state.value.readerImages &&
                        controller.state.value.readerLoading.isEmpty() && !controller.state.value.busy
                }
                check(requests() == 1) { "The page being prefetched was requested ${requests()} times" }
            }
        } finally {
            System.clearProperty("fixture.reader.delay.index")
            runBlocking { controller.shutdown() }
        }
        println("DESKTOP_UI_OK=$mode")
        println("NETWORK_REQUESTS=0")
    }
}
