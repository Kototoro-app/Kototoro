package org.skepsun.kototoro.search.ui.compose

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.preference.PreferenceManager
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.StableSheetMaxScrimAlpha
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.shouldTrackGlassPress
import org.skepsun.kototoro.core.ui.preview.TabletPreviewCardStyle
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassBaseAlpha
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassBlurRadius
import org.skepsun.kototoro.main.ui.compose.FilterPanelGlassSurfaceAlpha

class SearchOverlayPanelGlassPolicyTest {

    @Test
    fun `only fixed drawer and sheet radii share instances across panels`() {
        for (radius in listOf(24.dp, 28.dp)) {
            val shape = searchFilterGlassShape(radius)
            assertSame(shape, searchFilterGlassShape(radius))
            assertEquals(radius, shape.original.cornerRadius)
        }
        assertNotSame(searchFilterGlassShape(16.dp), searchFilterGlassShape(16.dp))
    }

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
    fun `frosted filter drawer matches favourites filter glass policy across normal and degraded states`() {
        assertEquals(16.dp, FILTER_DRAWER_BLUR_RADIUS)
        assertEquals(FilterPanelGlassBlurRadius, FILTER_DRAWER_BLUR_RADIUS)
        assertEquals(0.48f, FILTER_DRAWER_BASE_ALPHA)
        assertEquals(FilterPanelGlassBaseAlpha, FILTER_DRAWER_BASE_ALPHA)
        assertEquals(0.72f, FILTER_DRAWER_SURFACE_ALPHA)
        assertEquals(FilterPanelGlassSurfaceAlpha, FILTER_DRAWER_SURFACE_ALPHA)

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
    fun `opaque filter backdrop base keeps opaque background and falls back to opaque surface for artwork blur`() {
        val opaqueBackground = Color(0xFF121216)
        val artworkSurface = Color(0xFF0A0A0E).copy(alpha = 0.45f)

        assertEquals(
            opaqueBackground,
            resolveOpaqueFilterBackdropBaseColor(
                background = opaqueBackground,
                surface = artworkSurface,
            ),
        )
        assertEquals(
            Color(0xFF0A0A0E),
            resolveOpaqueFilterBackdropBaseColor(
                background = Color.Transparent,
                surface = artworkSurface,
            ),
        )
        assertEquals(
            Color(0xFF0A0A0E),
            resolveOpaqueFilterBackdropBaseColor(
                background = Color(0x80121216),
                surface = artworkSurface,
            ),
        )
    }

    @Test
    fun `compact filter sheet uses lighter scrim when frosted and standard scrim when solid`() {
        assertEquals(0.32f, resolveFilterSheetScrimAlpha(useFrosted = true))
        assertEquals(StableSheetMaxScrimAlpha, resolveFilterSheetScrimAlpha(useFrosted = false))
    }

    @Test
    fun `filter panel backdrop enables auto compositing, quality scale, and optional bottom clipping`() {
        assertEquals(1f, filterPanelEffectInputScale(BackdropQuality.QUALITY))
        assertEquals(0.5f, filterPanelEffectInputScale(BackdropQuality.BALANCED))
        assertEquals(0.5f, filterPanelEffectInputScale(BackdropQuality.PERFORMANCE))

        val base = object : Backdrop {
            override val isCoordinatesDependent: Boolean = true
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) = Unit
        }
        val drawerBackdrop = filterPanelBackdrop(base)
        assertTrue(drawerBackdrop.prefersAutoCompositing)
        assertTrue(drawerBackdrop.isCoordinatesDependent)
        assertFalse(drawerBackdrop is BottomClippedBackdrop)

        var visibleHeight = 640f
        val sheetBackdrop = filterPanelBackdrop(base) { visibleHeight }
        assertTrue(sheetBackdrop.prefersAutoCompositing)
        assertTrue(sheetBackdrop.isCoordinatesDependent)
        assertTrue(sheetBackdrop is BottomClippedBackdrop)
        assertEquals(640f, (sheetBackdrop as BottomClippedBackdrop).visibleHeightPx)
        visibleHeight = 1280f
        assertEquals(1280f, sheetBackdrop.visibleHeightPx)
        visibleHeight = -40f
        assertEquals(0f, sheetBackdrop.visibleHeightPx)

        val previousScale = BackdropQuality.inputScale
        try {
            BackdropQuality.inputScale = BackdropQuality.BALANCED
            assertEquals(0.5f, drawerBackdrop.effectInputScale)
            assertEquals(0.5f, sheetBackdrop.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.PERFORMANCE
            assertEquals(0.5f, drawerBackdrop.effectInputScale)
            assertEquals(0.5f, sheetBackdrop.effectInputScale)

            BackdropQuality.inputScale = BackdropQuality.QUALITY
            assertEquals(1f, drawerBackdrop.effectInputScale)
            assertEquals(1f, sheetBackdrop.effectInputScale)
        } finally {
            BackdropQuality.inputScale = previousScale
        }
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
