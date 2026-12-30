package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage

class DesktopSmartZoomModelTest {
    @Test
    fun `the bundled model finds a balloon and its lettering`() = runBlocking {
        val image = BufferedImage(416, 896, BufferedImage.TYPE_BYTE_GRAY)
        image.createGraphics().run {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = Color.GRAY
            fillRect(0, 0, 416, 896)
            color = Color.WHITE
            fillOval(130, 380, 160, 110)
            color = Color.BLACK
            stroke = BasicStroke(2f)
            drawOval(130, 380, 160, 110)
            font = Font(Font.SANS_SERIF, Font.BOLD, 15)
            listOf("DO YOU REALLY", "THINK THIS IS", "A GOOD IDEA?").forEachIndexed { line, text ->
                drawString(text, 210 - fontMetrics.stringWidth(text) / 2, 422 + line * 18)
            }
            dispose()
        }
        val input = FloatArray(416 * 896) { image.raster.getSample(it % 416, it / 416, 0) / 255f }
        val model = DesktopSmartZoomModel()
        val grid = checkNotNull(model.run(input, 416, 896))
        model.release()
        val cells = 52 * 112
        val middle = 435 / 8 * 52 + 210 / 8
        val far = 100 / 8 * 52 + 210 / 8
        for (plane in 0..1) {
            assertTrue(grid.scores[plane * cells + middle] > .5f) { "plane $plane: ${grid.scores[plane * cells + middle]}" }
            assertTrue(grid.scores[plane * cells + far] < .1f)
        }
        val left = grid.edges[4 * cells + middle]
        assertTrue(210 / 8 * 8 + 4 - left in 120f..140f) { "balloon starts at ${210 / 8 * 8 + 4 - left}" }
    }
}
