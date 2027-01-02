package org.skepsun.kototoro.core.ui.compose

import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropQuality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImmersiveEdgeBlurTest {

    @Test
    fun `blur radius is linear across the entire band at both edges`() {
        for (edge in ImmersiveEdge.entries) {
            for (radius in listOf(0f, 16f, 48f)) {
                val stops = immersiveEdgeBlurRadiusStops(edge, radius.dp)
                    .map { it.fraction to it.radius.value }
                    .sortedBy { it.first }
                for (index in 0..100) {
                    val position = index / 100f
                    val strength = if (edge == ImmersiveEdge.TOP) 1f - position else position
                    assertEquals(radius * strength, sample(stops, position), 0.0001f, "$edge at $position")
                }
            }
        }
    }

    @Test
    fun `Android 12 cross-fades adjacent radii without changing the band opacity`() {
        for (edge in ImmersiveEdge.entries) {
            val masks = ImmersiveEdgeBlurSteps.map { step ->
                step.radiusFraction to immersiveEdgeBlurMaskStops(step, edge).map { it.first to it.second.alpha }
            }
            for (index in 0..100) {
                val position = index / 100f
                val strength = if (edge == ImmersiveEdge.TOP) 1f - position else position
                var opacity = 0f
                var radius = 0f
                for ((radiusFraction, mask) in masks) {
                    val alpha = sample(mask, position)
                    opacity = alpha + opacity * (1f - alpha)
                    radius = radiusFraction * alpha + radius * (1f - alpha)
                }
                assertEquals(1f, opacity, 0.0001f, "$edge opacity at $position")
                assertEquals(strength, radius, 0.0001f, "$edge radius mixture at $position")
            }
        }
    }

    @Test
    fun `variable blur follows the glass quality and keeps the page resolution on Quality`() {
        // 16 dp at 420 dpi.
        assertEquals(1f, immersiveEdgeBlurResolution(BackdropQuality.QUALITY, 42f))
        assertEquals(0.5f, immersiveEdgeBlurResolution(BackdropQuality.BALANCED, 42f))
        assertEquals(0.5f, immersiveEdgeBlurResolution(BackdropQuality.PERFORMANCE, 42f))
    }

    @Test
    fun `half resolution copy never mixes with the page over more than a sixth of the band`() {
        for (radiusPx in 1..160) {
            if (immersiveEdgeBlurResolution(BackdropQuality.BALANCED, radiusPx.toFloat()) == 1f) continue
            for (edge in ImmersiveEdge.entries) {
                val stops = immersiveEdgeBlurCopyStops(edge, radiusPx.toFloat()).map { it.first to it.second.alpha }
                val contentSide = if (edge == ImmersiveEdge.TOP) 1f - 1f / 6f else 1f / 6f
                assertEquals(1f, sample(stops, contentSide), 0.001f, "$edge $radiusPx px")
            }
        }
        assertEquals(1f, immersiveEdgeBlurResolution(BackdropQuality.BALANCED, 23.9f))
    }

    @Test
    fun `half resolution copy is opaque wherever the blur can hide it and gone at the content side`() {
        for (edge in ImmersiveEdge.entries) {
            for (radiusPx in listOf(24f, 42f, 52f, 160f)) {
                val stops = immersiveEdgeBlurCopyStops(edge, radiusPx).map { it.first to it.second.alpha }
                val positions = stops.map { it.first }
                assertEquals(positions.sorted().distinct(), positions, "$edge $radiusPx px")
                for (index in 0..100) {
                    val position = index / 100f
                    val strength = if (edge == ImmersiveEdge.TOP) 1f - position else position
                    val expected = (radiusPx * strength / 4f).coerceAtMost(1f)
                    assertEquals(expected, sample(stops, position), 0.003f, "$edge $radiusPx px at $position")
                }
            }
        }
    }

    @Test
    fun `half resolution copy of the default main shell blur covers nine tenths of a tall band`() {
        // 16 dp at 420 dpi.
        val stops = immersiveEdgeBlurCopyStops(ImmersiveEdge.TOP, 42f)
        assertTrue(sample(stops.map { it.first to it.second.alpha }, 0.9f) > 0.99f)
    }

    private fun sample(stops: List<Pair<Float, Float>>, position: Float): Float {
        val upper = stops.indexOfFirst { it.first >= position }
        if (upper <= 0) return stops.first().second
        val (start, startValue) = stops[upper - 1]
        val (end, endValue) = stops[upper]
        val fraction = (position - start) / (end - start)
        return startValue + fraction * (endValue - startValue)
    }
}
