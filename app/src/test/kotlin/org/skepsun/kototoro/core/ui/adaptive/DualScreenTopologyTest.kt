package org.skepsun.kototoro.core.ui.adaptive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DualScreenTopologyTest {
    private fun display(
        id: Int,
        origin: DisplayOrigin = DisplayOrigin.BUILT_IN,
        name: String = "Panel",
        width: Int = 1920,
        height: Int = 1080,
        rotation: Int = 0,
        active: Boolean = true,
        private: Boolean = false,
        secure: Boolean = true,
    ) = DualScreenDisplay(id, name, width, height, rotation, origin, active, private, secure)

    private fun topology(
        displays: List<DualScreenDisplay>,
        currentId: Int? = 17,
        gamepad: Boolean = true,
        builtInGamepad: Boolean = true,
        manufacturer: String = "Example",
        model: String = "Handheld",
        canIdentify: Boolean = true,
        product: String = "",
    ) = DualScreenTopology.resolve(
        currentId, displays, gamepad, builtInGamepad, manufacturer, model, canIdentify, product,
    )

    @Test
    fun `independent built in panels choose the other panel from either direction`() {
        val panels = listOf(display(17), display(42))
        val first = topology(panels)
        val second = topology(panels, currentId = 42)
        assertTrue(first.isDualScreenHandheld)
        assertEquals(DualScreenRole.HANDHELD_SCREEN, first.role)
        assertEquals(42, first.secondaryDisplayId)
        assertEquals(17, second.secondaryDisplayId)
        assertNull(topology(panels, currentId = null).secondaryDisplayId)
    }

    @Test
    fun `no misclassification of phone or tablet with controller and external monitor`() {
        val panels = listOf(display(17), display(42, DisplayOrigin.EXTERNAL))
        assertFalse(topology(panels).isDualScreenHandheld)
        assertFalse(topology(listOf(display(17))).isDualScreenHandheld)
        assertFalse(topology(panels, builtInGamepad = false).isDualScreenHandheld)
    }

    @Test
    fun `foldables without built in game controls remain standard even with external controller`() {
        val panels = listOf(display(17), display(42))
        assertFalse(topology(panels, builtInGamepad = false).isDualScreenHandheld)
        assertFalse(topology(panels, gamepad = false, builtInGamepad = false).isDualScreenHandheld)
        assertFalse(topology(listOf(display(17), display(42, active = false)), builtInGamepad = false).isDualScreenHandheld)
    }

    @Test
    fun `private virtual unknown and ambiguous topologies fail closed`() {
        assertFalse(topology(listOf(display(17), display(42, private = true))).isDualScreenHandheld)
        assertFalse(topology(listOf(display(17), display(42, DisplayOrigin.UNKNOWN))).isDualScreenHandheld)
        assertFalse(topology(listOf(display(17), display(42), display(81))).isDualScreenHandheld)
    }

    @Test
    fun `trusted pair ignores an external monitor and cannot launch from it`() {
        val panels = listOf(display(17), display(42), display(99, DisplayOrigin.EXTERNAL))
        assertEquals(42, topology(panels).secondaryDisplayId)
        assertNull(topology(panels, currentId = 99).secondaryDisplayId)
    }

    @Test
    fun `display and controller changes recompute eligibility without a remembered ID`() {
        val original = topology(listOf(display(17), display(42)))
        assertEquals(42, original.secondaryDisplayId)
        assertNull(topology(listOf(display(17))).secondaryDisplayId)
        assertNull(topology(listOf(display(17), display(42)), builtInGamepad = false).secondaryDisplayId)
        assertEquals(70, topology(listOf(display(17), display(70, rotation = 1))).secondaryDisplayId)
    }

    @Test
    fun `sleeping secondary does not reset handheld mode but cannot launch until on`() {
        val panels = listOf(display(17), display(42, active = false))
        val sleeping = topology(panels)
        assertTrue(sleeping.isDualScreenHandheld)
        assertNull(sleeping.secondaryDisplayId)
        assertEquals(42, topology(listOf(panels.first(), panels.last().copy(isActive = true))).secondaryDisplayId)
    }

    @Test
    fun `legacy Thor profile requires model name actual panel geometry and public secure second display`() {
        val panels = listOf(
            display(17, DisplayOrigin.UNKNOWN),
            display(90, DisplayOrigin.UNKNOWN, "Screen-2", width = 1080, height = 1240, rotation = 1),
        )
        fun thor(displays: List<DualScreenDisplay>, model: String = "AYN Thor", identify: Boolean = false) =
            topology(displays, model = model, manufacturer = "AYN", builtInGamepad = false, canIdentify = identify)
        assertEquals(90, thor(panels).secondaryDisplayId)
        assertNull(thor(panels, model = "AYN Odin").secondaryDisplayId)
        assertNull(thor(panels, identify = true).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(name = "HDMI"))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(origin = DisplayOrigin.EXTERNAL))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(isSecure = false))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(isPrivate = true))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(isActive = false))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(width = 1024))).secondaryDisplayId)
    }

    @Test
    fun `legacy Retroid requires independently corroborated native sizes, dpi and refresh modes`() {
        val panels = listOf(
            display(17, DisplayOrigin.UNKNOWN).copy(densityDpi = 369, refreshRates = setOf(60, 120)),
            display(90, DisplayOrigin.UNKNOWN, width = 1280, height = 960)
                .copy(densityDpi = 320, refreshRates = setOf(60, 120)),
        )
        fun retroid(displays: List<DualScreenDisplay>, model: String = "Retroid Pocket Duo") =
            topology(displays, manufacturer = "Moorechip", model = model, builtInGamepad = false, canIdentify = false)
        assertEquals(90, retroid(panels).secondaryDisplayId)
        assertEquals(90, retroid(panels, model = "Retroid Pocket Duo Lite Plus").secondaryDisplayId)
        assertNull(retroid(panels, model = "Retroid Pocket 5").secondaryDisplayId)
        assertNull(retroid(listOf(panels.first(), panels.last().copy(origin = DisplayOrigin.EXTERNAL))).secondaryDisplayId)
        assertNull(retroid(listOf(panels.first(), panels.last().copy(refreshRates = setOf(60)))).secondaryDisplayId)
        assertNull(retroid(listOf(panels.first(), panels.last().copy(densityDpi = 160))).secondaryDisplayId)
    }

    @Test
    fun `legacy Pocket DS requires stock product and high refresh upper panel alongside native secondary`() {
        val panels = listOf(
            display(17, DisplayOrigin.UNKNOWN).copy(refreshRates = setOf(60, 90, 120, 144, 165)),
            display(90, DisplayOrigin.UNKNOWN, width = 1024, height = 768),
        )
        fun pocket(displays: List<DualScreenDisplay>, product: String = "AYANEO_PocketDS") =
            topology(displays, model = "Pocket DS", product = product, builtInGamepad = false, canIdentify = false)
        assertEquals(90, pocket(panels).secondaryDisplayId)
        assertNull(pocket(panels, product = "other").secondaryDisplayId)
        assertNull(pocket(listOf(panels.first().copy(refreshRates = setOf(60)), panels.last())).secondaryDisplayId)
        assertNull(pocket(listOf(panels.first(), panels.last().copy(origin = DisplayOrigin.EXTERNAL))).secondaryDisplayId)
    }

    @Test
    fun `known handheld can retain controller ui with missing panel without allowing companion`() {
        val current = display(17, DisplayOrigin.UNKNOWN).copy(isDefaultDisplay = true)
        val known = topology(
            listOf(current), manufacturer = "AYN", model = "AYN Thor",
            gamepad = false, builtInGamepad = false, canIdentify = false,
        )
        assertTrue(known.isKnownHandheld)
        assertTrue(known.prefersControllerUi)
        assertFalse(known.isDualScreenHandheld)
        assertNull(known.secondaryDisplayId)
        val withExternal = topology(
            listOf(current, display(54, DisplayOrigin.EXTERNAL)), currentId = 54,
            manufacturer = "AYN", model = "AYN Thor", canIdentify = false,
        )
        assertFalse(withExternal.prefersControllerUi)
        assertNull(withExternal.secondaryDisplayId)
        assertFalse(topology(listOf(current)).prefersControllerUi)
    }
}
