package org.skepsun.kototoro.desktop.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.SharedGlassPreset
import org.skepsun.kototoro.source.host.FileSourcePreferenceStore
import java.nio.file.Path

/** The desktop glass tuner keeps Android's model: shared defaults, Global + per-role overrides, presets, persistence. */
class DesktopGlassSettingsTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `an untouched install reads the shared refraction defaults and the master switch is on`() {
        FileSourcePreferenceStore(directory).use { prefs ->
            val model = DesktopGlassSettings(prefs.open("glass")).model.value
            assertTrue(model.enabled)
            assertTrue(SharedGlassPreset.REFRACTION.matches(model.tuning))
        }
    }

    @Test
    fun `values, role overrides and presets survive reopening the store`() {
        FileSourcePreferenceStore(directory).use { prefs ->
            val glass = DesktopGlassSettings(prefs.open("glass"))
            glass.setValue(GlassTuningScope.GLOBAL, GlassTuningParam.BLUR_RADIUS_DP, 20f)
            glass.setFollowGlobal(GlassTuningScope.MENU, GlassTuningParam.SURFACE_ALPHA, false)
            glass.setValue(GlassTuningScope.MENU, GlassTuningParam.SURFACE_ALPHA, .9f)
            glass.setEnabled(false)
        }
        FileSourcePreferenceStore(directory).use { prefs ->
            val model = DesktopGlassSettings(prefs.open("glass")).model.value
            assertFalse(model.enabled)
            assertEquals(20f, model.tuning.value(GlassTuningScope.GLOBAL, GlassTuningParam.BLUR_RADIUS_DP))
            // Roles still following Global see the new value; the overridden one keeps its own.
            assertEquals(20f, model.tuning.value(GlassTuningScope.TOP_BAR, GlassTuningParam.BLUR_RADIUS_DP))
            assertEquals(.9f, model.tuning.value(GlassTuningScope.MENU, GlassTuningParam.SURFACE_ALPHA))
        }
    }

    @Test
    fun `applying a preset replaces Global, resets role overrides and is recognised again`() {
        FileSourcePreferenceStore(directory).use { prefs ->
            val glass = DesktopGlassSettings(prefs.open("glass"))
            glass.setFollowGlobal(GlassTuningScope.PILL_CONTROL, GlassTuningParam.LENS_AMOUNT_DP, false)
            glass.applyPreset(SharedGlassPreset.CONTROL_CENTER)
            assertTrue(SharedGlassPreset.CONTROL_CENTER.matches(glass.model.value.tuning))
            glass.applyPreset(SharedGlassPreset.CLEAN)
            assertTrue(SharedGlassPreset.CLEAN.matches(glass.model.value.tuning))
            glass.restoreDefaults()
            assertTrue(SharedGlassPreset.REFRACTION.matches(glass.model.value.tuning))
        }
    }

    @Test
    fun `a custom preset captures the current tuning and can be applied and deleted`() {
        FileSourcePreferenceStore(directory).use { prefs ->
            val glass = DesktopGlassSettings(prefs.open("glass"))
            glass.setValue(GlassTuningScope.GLOBAL, GlassTuningParam.SURFACE_ALPHA, .7f)
            glass.saveCustomPreset("  mine ")
            val saved = glass.model.value.customPresets.single()
            assertEquals("mine", saved.name)
            glass.restoreDefaults()
            assertFalse(saved.matches(glass.model.value.tuning))
            glass.applyCustom(saved)
            assertEquals(.7f, glass.model.value.tuning.value(GlassTuningScope.GLOBAL, GlassTuningParam.SURFACE_ALPHA))
            glass.deleteCustomPreset(saved.id)
            assertTrue(glass.model.value.customPresets.isEmpty())
        }
    }
}
