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
    ) = DualScreenTopology.resolve(
        currentId, displays, gamepad, builtInGamepad, manufacturer, model, canIdentify,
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
        assertFalse(topology(listOf(display(17), display(42, active = false))).isDualScreenHandheld)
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
        assertNull(thor(listOf(panels.first(), panels.last().copy(isSecure = false))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(isPrivate = true))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(isActive = false))).secondaryDisplayId)
        assertNull(thor(listOf(panels.first(), panels.last().copy(width = 1024))).secondaryDisplayId)
    }
}
