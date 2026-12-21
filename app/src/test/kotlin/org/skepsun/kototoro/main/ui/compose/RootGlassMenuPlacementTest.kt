package org.skepsun.kototoro.main.ui.compose

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.kyant.backdrop.Backdrop
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RootGlassMenuPlacementTest {

    @Test
    fun `menu panel backdrop enables auto compositing`() {
        val base = object : Backdrop {
            override val isCoordinatesDependent: Boolean = true
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) = Unit
        }
        val wrapped = menuPanelBackdrop(base)
        assertTrue(wrapped.prefersAutoCompositing)
        assertTrue(wrapped.isCoordinatesDependent)
    }

    @Test
    fun `compact RTL anchors the menu to the physical left edge of More`() {
        val offset = calculateRootGlassMenuOffset(
            rootSize = IntSize(412, 800),
            menuSize = IntSize(200, 320),
            anchorBounds = Rect(26f, 676f, 98f, 732f),
            gapPx = 12,
            openAboveAnchor = true,
            rtl = true,
        )
        assertEquals(IntOffset(26, 344), offset)
    }

    @Test
    fun `both rail positions open toward the page and center on More`() {
        fun offset(left: Float) = calculateRootGlassMenuOffset(
            rootSize = IntSize(750, 832),
            menuSize = IntSize(240, 320),
            anchorBounds = Rect(left, 500f, left + 60f, 556f),
            gapPx = 12,
            openAboveAnchor = false,
            openBesideAnchor = true,
        )
        assertEquals(IntOffset(430, 368), offset(682f))
        assertEquals(IntOffset(80, 368), offset(8f))
    }

    @Test
    fun `bottom anchor opens menu above itself`() {
        val offset = calculateRootGlassMenuOffset(
            rootSize = IntSize(width = 1080, height = 1920),
            menuSize = IntSize(width = 320, height = 480),
            anchorBounds = Rect(left = 920f, top = 1740f, right = 1000f, bottom = 1820f),
            gapPx = 12,
            openAboveAnchor = true,
        )

        assertEquals(IntOffset(x = 680, y = 1248), offset)
    }

    @Test
    fun `top anchor keeps default downward placement`() {
        val offset = calculateRootGlassMenuOffset(
            rootSize = IntSize(width = 1080, height = 1920),
            menuSize = IntSize(width = 320, height = 480),
            anchorBounds = Rect(left = 920f, top = 80f, right = 1000f, bottom = 160f),
            gapPx = 12,
            openAboveAnchor = false,
        )

        assertEquals(IntOffset(x = 680, y = 172), offset)
    }

    @Test
    fun `placement is clamped inside root bounds`() {
        val offset = calculateRootGlassMenuOffset(
            rootSize = IntSize(width = 300, height = 400),
            menuSize = IntSize(width = 360, height = 480),
            anchorBounds = Rect(left = -40f, top = 20f, right = 20f, bottom = 80f),
            gapPx = 12,
            openAboveAnchor = true,
        )

        assertEquals(IntOffset.Zero, offset)
    }
}
