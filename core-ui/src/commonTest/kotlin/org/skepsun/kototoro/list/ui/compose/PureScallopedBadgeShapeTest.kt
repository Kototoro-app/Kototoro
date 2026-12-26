package org.skepsun.kototoro.list.ui.compose

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PureScallopedBadgeShapeTest {

    @Test
    fun generatesBoundedScallopedVerticesForSquareAndWideBadges() {
        val squareVertices = scallopedBadgeVertices(width = 48f, height = 48f, lobes = 8, scallopDepth = 0.085f)
        assertEquals(96, squareVertices.size)
        val minX = squareVertices.minOf { it.x }
        val maxX = squareVertices.maxOf { it.x }
        val minY = squareVertices.minOf { it.y }
        val maxY = squareVertices.maxOf { it.y }
        assertTrue(minX >= -0.01f && maxX <= 48.01f)
        assertTrue(minY >= -0.01f && maxY <= 48.01f)
        assertTrue((maxX - minX) > 36f)

        val wideVertices = scallopedBadgeVertices(width = 72f, height = 40f, lobes = 8, scallopDepth = 0.085f)
        val wideWidth = wideVertices.maxOf { it.x } - wideVertices.minOf { it.x }
        val wideHeight = wideVertices.maxOf { it.y } - wideVertices.minOf { it.y }
        assertTrue(wideWidth > wideHeight)
    }

    @Test
    fun handlesZeroSizeWithoutNativePathAllocation() {
        val shape = PureScallopedBadgeShape()
        assertTrue(scallopedBadgeVertices(0f, 40f).isEmpty())
        val outline = shape.createOutline(Size.Zero, LayoutDirection.Ltr, Density(1f))
        val rectOutline = assertIs<Outline.Rectangle>(outline)
        assertEquals(Rect.Zero, rectOutline.rect)
    }
}
