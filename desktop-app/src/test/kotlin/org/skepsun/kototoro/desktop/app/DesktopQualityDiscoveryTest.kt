package org.skepsun.kototoro.desktop.app

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import java.nio.file.Files
import java.nio.file.Path

internal class DesktopQualityDiscoveryTest {
    @TempDir lateinit var directory: Path
    @Test fun browseAndManagedSourcesReflectCachedScoresAndWithdrawal() =
        DesktopProbes.run("source-quality-discovery", directory.resolve("fixture"), 150)
}

/** Use the real cache, catalog and two user-facing screens, never a live community server or a user's settings. */
internal object DesktopQualityDiscoveryProbe {
    @OptIn(ExperimentalTestApi::class)
    fun run(args: Array<String>) {
        val root = Path.of(args[1])
        val output = Files.createDirectories(Path.of(args[3]))
        val now = System.currentTimeMillis()
        val generatedAt = now / 1_000
        val region = "GLOBAL"
        val medium = SourceMedium.MANGA.wire
        val eligible = "MIHON_9007199254740993"
        val sparse = "MIHON_9007199254740995"
        // Identical high stability scores, different confidence: the sparse source must never inherit the other badge.
        val rows = listOf(eligible, sparse).map { id ->
            SourceScoreEntity(id, medium, region, 1.0, 0.10, 100.0, 80L, 0.0, generatedAt)
        }
        runBlocking { DesktopRuntime.open(root).use { it.database.getSourceScoreDao().replaceAll(rows) } }
        val prefs = Files.createDirectories(root.resolve("source-score"))
        Files.writeString(prefs.resolve("settings"), "true|false|GLOBAL")
        Files.writeString(prefs.resolve("snapshot"), SourceScoreSyncState(
            region = region, generatedAt = generatedAt, rows = 2, checkedAt = now,
            regionSamples = mapOf(SourceScoreSyncState.regionSamplesKey(eligible, medium) to 100,
                SourceScoreSyncState.regionSamplesKey(sparse, medium) to 1),
        ).encode())
        val session = runBlocking { DesktopSession.open(root) }
        val controller = DesktopController(session)
        try {
            runDesktopComposeUiTest(width = 1320, height = 940) {
                setContent { DesktopApp(controller) }
                fun idle() {
                    waitUntil(timeoutMillis = 30_000) { !controller.state.value.busy }
                    waitForIdle()
                    check(controller.state.value.error == null) { controller.state.value.error.orEmpty() }
                }
                fun shot(name: String) {
                    Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).use { image ->
                        image.encodeToData()!!.use { Files.write(output.resolve("source-discovery-$name.png"), it.bytes) }
                    }
                }
                fun label() = hasText("Stable", substring = true) or hasText("稳定", substring = true) or
                    hasContentDescription("Stable", substring = true) or hasContentDescription("稳定", substring = true)
                fun checkBadge(inside: String, visible: Boolean) {
                    val badges = onAllNodes(label() and hasAnyAncestor(hasTestTag(inside)), useUnmergedTree = true)
                    if (visible) waitUntil(timeoutMillis = 20_000) { badges.fetchSemanticsNodes().isNotEmpty() }
                    badges.assertCountEquals(if (visible) 1 else 0)
                }
                idle()
                runBlocking {
                    controller.importJar(Path.of(args[2])).join()
                    controller.importJar(Path.of(args[6])).join()
                }
                idle()
                // Open the window through the same routes as a reader. A sparse row still renders normally.
                onNodeWithTag("source:$eligible").assertExists()
                onNodeWithTag("source:$sparse").assertExists()
                checkBadge("source-pane", true)
                shot("browse")
                onNodeWithTag("source-grid-extensions").performClick()
                waitUntil(timeoutMillis = 20_000) { controller.state.value.screen == DesktopScreen.EXTENSIONS }
                idle()
                onNodeWithTag("source-enable-list").assertExists()
                checkBadge("source-enable-list", true)
                shot("manager")
                check(runBlocking { session.scores.host.configure(false, false, region) })
                idle()
                checkBadge("source-enable-list", false)
                onNodeWithTag("nav:浏览").performClick()
                waitUntil(timeoutMillis = 20_000) { controller.state.value.screen == DesktopScreen.EXPLORE }
                idle()
                onNodeWithTag("source:$eligible").assertExists()
                checkBadge("source-pane", false)
                check(!session.scores.host.state.value.settings.upload)
            }
        } finally {
            runBlocking { session.close() }
        }
        println("DESKTOP_UI_OK=source-quality-discovery")
    }
}

