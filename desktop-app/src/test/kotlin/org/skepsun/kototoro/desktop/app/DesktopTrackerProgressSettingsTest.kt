package org.skepsun.kototoro.desktop.app

import org.skepsun.kototoro.tracking.domain.TrackingTitleLanguage
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun titlePreferenceSurvivesRestartWithoutEnablingSync() {
        FileSourcePreferenceStore(directory).use {
            DesktopTrackerProgressSettings(it.open("desktop_tracking")).setTitleLanguage(TrackingTitleLanguage.NATIVE)
        }
        FileSourcePreferenceStore(directory).use {
            val settings = DesktopTrackerProgressSettings(it.open("desktop_tracking"))
            assertEquals(TrackingTitleLanguage.NATIVE, settings.titleLanguage.value)
            assertFalse(settings.enabled.value)
        }
    }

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
