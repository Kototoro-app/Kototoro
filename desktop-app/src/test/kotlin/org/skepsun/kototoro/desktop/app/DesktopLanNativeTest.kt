package org.skepsun.kototoro.desktop.app

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DesktopLanNativeTest {
    @TempDir lateinit var root: Path

    @Test
    fun regularBuildHidesFeatureWithoutAnInstalledComponent() {
        assertFalse(DesktopLanNative.installed(null, false).available())
        assertFalse(DesktopLanNative.installed(root.toString(), false).available())
        assertFalse(DesktopLanNative.installed("relative-path", false).available())
        assertTrue(DesktopLanNative.installed(null, true).available())
    }

    @Test
    fun installedBundleRequiresAnIntactReceipt() {
        val dir = Files.createDirectories(root.resolve("lan-pairing"))
        val file = dir.resolve(System.mapLibraryName("kototoro_lan_pairing"))
        val data = "synthetic binary payload".encodeToByteArray()
        Files.write(file, data)
        val entry = DesktopLanNative.installed(root.toString(), false)
        assertFalse(entry.available())
        Files.writeString(dir.resolve("SHA256"), MessageDigest.getInstance("SHA-256").digest(data).toHexString() + "\n")
        assertTrue(entry.available())
        assertEquals(file.toRealPath(), entry.verifiedPath())
        Files.writeString(file, "not the packaged native library")
        assertFalse(entry.available())
        assertNull(entry.verifiedPath())
        assertThrows(UnsatisfiedLinkError::class.java) { entry.load() }
        val developer = DesktopLanNative.installed(root.toString(), true)
        assertFalse(developer.available())
        assertThrows(UnsatisfiedLinkError::class.java) { developer.load() }
    }
}
