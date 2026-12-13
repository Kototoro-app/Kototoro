package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.skepsun.kototoro.core.library.DesktopLanPeerSession
import org.skepsun.kototoro.core.library.LibraryLanProgressSync

@OptIn(ExperimentalTestApi::class)
class DesktopLanSettingsTest {
    @TempDir lateinit var root: Path

    @Test
    fun experimentDoesNotOpenTheIdentityUntilTheUserOpensTheSettings() {
        val runtime = runBlocking { DesktopRuntime.open(root.resolve("profile")) }
        try {
            val starts = AtomicInteger()
            val stored = object : DesktopDriveCredentialStore {
                var credential: String? = null
                override fun read() = credential
                override fun write(value: String) { credential = value }
                override fun clear() { credential = null }
            }
            runDesktopComposeUiTest(width = 720, height = 680) {
                val experimental = mutableStateOf(false)
                setContent {
                    DesktopTheme(DesktopAppearance.LIGHT) {
                        DesktopLanEntry(experimental.value, true, openSession = {
                            starts.incrementAndGet()
                            DesktopLanIdentity.open(root, stored) { keys, pass, grants ->
                                DesktopLanPeerSession(keys, pass, grants, "Fixture", LibraryLanProgressSync(runtime.database)) { emptySet() }
                            }
                        }, refresh = {})
                    }
                }
                val driveNotice = AndroidStrings["lan_sync_drive_notice"]
                onNodeWithTag("desktop-lan-open").assertDoesNotExist()
                onNodeWithText(driveNotice).assertDoesNotExist()
                runOnIdle { assertEquals(0, starts.get()); experimental.value = true }
                onNodeWithTag("desktop-lan-open").assertIsDisplayed()
                onNodeWithText(driveNotice).assertIsDisplayed()
                runOnIdle { assertEquals(0, starts.get()) }
                onNodeWithTag("desktop-lan-open").performClick()
                val empty = AndroidStrings["lan_sync_no_devices"]
                waitUntil(timeoutMillis = 10_000) { onAllNodes(androidx.compose.ui.test.hasText(empty)).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(empty).assertIsDisplayed()
                assertEquals(1, starts.get())
            }
        } finally { runtime.close() }
    }
}
