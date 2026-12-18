package org.skepsun.kototoro.desktop.app

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.source.host.FileSourcePreferenceStore

internal class DesktopTrackerProgressSettingsTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun defaultsOffAndPersistsBothOptInAndOptOut() {
        FileSourcePreferenceStore(directory).use { files ->
            val settings = DesktopTrackerProgressSettings(files.open("desktop_tracking"))
            assertFalse(settings.enabled.value)
            settings.setEnabled(true)
            assertTrue(settings.enabled.value)
        }
        FileSourcePreferenceStore(directory).use { files ->
            val settings = DesktopTrackerProgressSettings(files.open("desktop_tracking"))
            assertTrue(settings.enabled.value)
            settings.setEnabled(false)
            assertFalse(settings.enabled.value)
        }
        FileSourcePreferenceStore(directory).use { files ->
            assertFalse(DesktopTrackerProgressSettings(files.open("desktop_tracking")).enabled.value)
        }
    }
}
