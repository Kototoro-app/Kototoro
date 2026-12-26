package org.skepsun.kototoro.core.ui.continuebar

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContinuePreviewMotionTest {

    private val motion = ContinuePreviewMotion(isRtl = false) {
        ContinuePreviewBounds(1_000f, 2_000f, ContinuePreviewInsets(20f, 80f, 20f, 60f), 1_100f, 90f, density = 3f)
    }.apply {
        anchor = ContinuePreviewRect(400f, 1_700f, 560f, 150f)
        contentHeight = 1_200f
    }

    private fun radius(size: Size, density: Float): Float =
        (motion.shape.createOutline(size, LayoutDirection.Ltr, Density(density)) as Outline.Rounded)
            .roundRect.topLeftCornerRadius.x

    @Test
    fun `effects at a reduced resolution get the same corners`() {
        for (height in listOf(100f, 150f, 600f, 1_200f)) {
            val full = Size(900f, height)
            for (scale in listOf(0.5f, 0.75f)) {
                assertEquals(scale * radius(full, 3f), radius(full * scale, 3f * scale), 0.01f, "$height at $scale")
            }
        }
        assertEquals(90f, radius(Size(960f, 1_200f), 3f), 0.01f)
    }

    @Test
    fun `the opened size is known before the motion ends`() {
        motion.progress = 0f
        val opened = motion.openedSize
        motion.progress = 1f
        assertEquals(Size(motion.rect.width, motion.rect.height), opened)
    }
}
