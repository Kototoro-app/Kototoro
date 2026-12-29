package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdge
import org.skepsun.kototoro.core.ui.compose.ImmersiveEdgeBlur
import org.skepsun.kototoro.reader.ui.compose.withReaderChromeAnimations

/** Record the page once, before either the frosted edges or the floating controls draw. */
@Composable
fun ReaderPageLayer(
    controlsVisible: Boolean,
    glassBackdrop: LayerBackdrop?,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    blurEnabled: Boolean = true,
    animationsEnabled: Boolean = true,
    hideMenuBlur: Boolean = false,
    content: @Composable () -> Unit,
) {
    // Hide the tint as well as the blur, even on devices that only render the tint.
    val showEdges = controlsVisible && !hideMenuBlur
    val visibility = remember { MutableTransitionState(showEdges) }
    visibility.targetState = showEdges
    val blur = blurEnabled && isRenderEffectSupported()
    // Material needs a source only for the duration of the menu, including its exit transition.
    val source = glassBackdrop ?: if (blur && (showEdges || !visibility.isIdle)) rememberLayerBackdrop() else null
    // The page records inside a layer of its own. Without it, anything that moves above the page (an options panel, its
    // scrim) redraws the shared layer and records the unchanged page again, so every blur reading it is filtered again.
    val record = if (source != null) Modifier.graphicsLayer().layerBackdrop(source) else Modifier
    Box(Modifier.fillMaxSize().then(record)) {
        content()
    }
    AnimatedVisibility(
        visibleState = visibility,
        enter = fadeIn().withReaderChromeAnimations(animationsEnabled),
        exit = fadeOut().withReaderChromeAnimations(animationsEnabled),
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            for (edge in ImmersiveEdge.entries) {
                val top = edge == ImmersiveEdge.TOP
                val band = if (top) 148.dp + topInset else 184.dp + bottomInset
                val height = minOf(band, maxHeight * 0.46f)
                val modifier = Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth()
                if (blur && source != null) {
                    ImmersiveEdgeBlur(source, edge, height, 20.dp, modifier)
                }
                Box(modifier.height(height).background(remember(edge) { readerEdgeTint(edge) }))
            }
        }
    }
}

// The tint remains visible over solid letterboxing where even a large blur has no effect.
private fun readerEdgeTint(edge: ImmersiveEdge): Brush {
    val stops = listOf(
        0f to Color(0xD03C3D42),
        0.34f to Color(0xAF55565B),
        0.62f to Color(0x8077787D),
        0.82f to Color(0x398D8E93),
        1f to Color(0x0096979B),
    )
    val ordered = if (edge == ImmersiveEdge.TOP) stops else stops.asReversed().map { (p, color) -> 1f - p to color }
    return Brush.verticalGradient(colorStops = ordered.toTypedArray())
}
