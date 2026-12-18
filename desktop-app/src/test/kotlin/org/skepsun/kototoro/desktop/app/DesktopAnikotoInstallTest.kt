package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** Opt-in regression using the unmodified official APK. Installation here makes no Anikoto site requests. */
class DesktopAnikotoInstallTest {
    @TempDir lateinit var dataDir: Path

    @Test
    fun officialAnikotoRegistersThroughTheDesktopApkImporter() {
        val apk = System.getProperty("kototoro.dex.real.apks")?.let(Path::of)?.resolve("Anikoto.apk")
        assumeTrue(apk != null && Files.isRegularFile(apk), "Set -PrealApkDirectory to a directory with Anikoto.apk")
        runBlocking {
            DesktopSession.open(dataDir).use { session ->
                val extension = session.importJar(requireNotNull(apk))
                val expected = "ANIYOMI_4697393375201558791"
                assertEquals(listOf(expected), extension.sources.map { it.source.name })
                val listing = session.sourceListings().single { it.source.name == expected }
                assertEquals("Anikoto", listing.displayName)
                assertTrue(listing.supportsLatest)
                assertTrue(session.sources.describe(expected).sortOrders.isNotEmpty())
            }
        }
    }
}
