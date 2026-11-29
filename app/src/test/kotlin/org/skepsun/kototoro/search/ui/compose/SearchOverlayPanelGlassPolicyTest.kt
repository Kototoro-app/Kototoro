package org.skepsun.kototoro.search.ui.compose

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.preference.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.shouldTrackGlassPress
import org.skepsun.kototoro.core.ui.preview.TabletPreviewCardStyle

class SearchOverlayPanelGlassPolicyTest {

    private val defaultGlassPrefs = GlassPrefs(
        isGlassEffectEnabled = true,
        isReducedVisualEffectsEnabled = false,
        immersiveStrengthPercent = 100,
        edgeBlurRadiusDp = 12,
        isTopImmersiveEdgeEnabled = true,
        isBottomImmersiveEdgeEnabled = true,
    )

    @Test
    fun `overlay panels disable container press zoom`() {
        assertFalse(SEARCH_OVERLAY_PANEL_PRESS_FEEDBACK_ENABLED)
        assertFalse(
            shouldTrackGlassPress(
                componentRole = GlassComponentRole.BottomPanel,
                pressFeedbackEnabled = SEARCH_OVERLAY_PANEL_PRESS_FEEDBACK_ENABLED,
            ),
        )
    }

    @Test
    fun `frosted filter drawer matches menu glass policy across normal and degraded states`() {
        assertEquals(0.48f, FILTER_DRAWER_BASE_ALPHA)
        assertEquals(0.62f, FILTER_DRAWER_SURFACE_ALPHA)

        assertTrue(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.MATERIAL_3_EXPRESSIVE,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs.copy(isGlassEffectEnabled = false),
                hasBackdrop = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs.copy(isReducedVisualEffectsEnabled = true),
                hasBackdrop = true,
                tuning = emptyGlassTuningState(),
            ),
        )
        assertFalse(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = false,
                tuning = emptyGlassTuningState(),
            ),
        )

        val menuDisabledTuning = emptyGlassTuningState().withValues(
            mapOf((GlassTuningScope.MENU to GlassTuningParam.GLASS_ENABLED) to 0f),
        )
        assertFalse(
            shouldUseFrostedFilterDrawerBackdrop(
                interfaceStyle = InterfaceStyle.IOS,
                prefs = defaultGlassPrefs,
                hasBackdrop = true,
                tuning = menuDisabledTuning,
            ),
        )
    }

    @Test
    fun `preview card styles expose classic and three Apple layouts with Apple Music as Android default`() {
        assertEquals(
            listOf(
                TabletPreviewCardStyle.CLASSIC,
                TabletPreviewCardStyle.APPLE_BOOKS,
                TabletPreviewCardStyle.APPLE_TV,
                TabletPreviewCardStyle.APPLE_MUSIC,
            ),
            TabletPreviewCardStyle.entries,
        )
        assertEquals(TabletPreviewCardStyle.APPLE_MUSIC, AppSettings.DEFAULT_TABLET_PREVIEW_CARD_STYLE)
    }

    @Test
    fun `tabletPreviewCardStyle defaults to Apple Music when key is missing or unknown and persists explicit choice`() {
        val context = mockk<Context>()
        val preferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val storedStrings = mutableMapOf<String, String?>()

        mockkStatic(PreferenceManager::class)
        try {
            every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
            every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns mockk<ConnectivityManager>()
            every { context.resources } returns mockk<Resources> {
                every { getStringArray(any()) } returns emptyArray()
            }
            every { preferences.edit() } returns editor
            every { preferences.contains(any()) } answers { firstArg<String>() in storedStrings }
            every { preferences.getBoolean(any(), any()) } answers { secondArg() }
            every { preferences.getInt(any(), any()) } answers { secondArg() }
            every { preferences.getString(any(), any()) } answers {
                val key = firstArg<String>()
                if (key in storedStrings) storedStrings[key] else secondArg()
            }
            every { preferences.getStringSet(any(), any()) } answers {
                (secondArg<Set<String>?>() ?: emptySet()).toMutableSet()
            }
            every { editor.putString(any(), any()) } answers {
                storedStrings[firstArg()] = secondArg()
                editor
            }

            val initial = AppSettings(context)
            assertEquals(TabletPreviewCardStyle.APPLE_MUSIC, initial.tabletPreviewCardStyle)

            for (style in TabletPreviewCardStyle.entries) {
                initial.tabletPreviewCardStyle = style
                val reloaded = AppSettings(context)
                assertEquals(style, reloaded.tabletPreviewCardStyle)
            }

            storedStrings[AppSettings.KEY_TABLET_PREVIEW_CARD_STYLE] = "UNKNOWN_STYLE"
            assertEquals(TabletPreviewCardStyle.APPLE_MUSIC, AppSettings(context).tabletPreviewCardStyle)
        } finally {
            unmockkStatic(PreferenceManager::class)
        }
    }
}
