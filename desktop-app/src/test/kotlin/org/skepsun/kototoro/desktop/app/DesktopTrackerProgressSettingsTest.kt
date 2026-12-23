package org.skepsun.kototoro.desktop.app

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.skepsun.kototoro.settings.compose.TrackerTitlePreference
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun sharedTitlePickerChangesLanguageAtPhoneAndDesktopWidths() {
        for (width in listOf(360, 760)) {
            FileSourcePreferenceStore(directory.resolve(width.toString())).use { files ->
                val settings = DesktopTrackerProgressSettings(files.open("desktop_tracking"))
                runDesktopComposeUiTest(width = width, height = 760) {
                    setContent {
                        DesktopTheme {
                            TrackerTitlePreference(
                                value = settings.titleLanguage.collectAsState().value,
                                onValueChange = settings::setTitleLanguage,
                            )
                        }
                    }
                    onNodeWithText(AndroidStrings["tracker_title_default"]).performClick()
                    onNodeWithText(AndroidStrings["tracker_title_en"]).performClick()
                    runOnIdle {
                        assertEquals(TrackingTitleLanguage.ENGLISH, settings.titleLanguage.value)
                        assertFalse(settings.enabled.value)
                    }
                }
            }
        }
    }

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
