package com.kyant.backdrop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density

/** A translated surface whose lower portion is outside its host's clip. */
interface BottomClippedBackdrop {
    /** Upper bound on visible local height in physical pixels, read during drawing. */
    val visibleHeightPx: Float
}

/**
 * A surface that changes its size in motion. Buffers as large as the surface would be allocated again for nearly every
 * frame, so the filtered input keeps one size and the shadow is drawn without a buffer of its own.
 */
interface ResizingBackdrop {
    /** The size the surface grows to in physical pixels, read during drawing. */
    val largestSize: Size
}

interface Backdrop {

    val isCoordinatesDependent: Boolean

    /** Relative sampling resolution for filtered copies of this source. Foreground content draws at native size. */
    val effectInputScale: Float get() = 1f

    /** True when the foreground uses source-over drawing and needs only the outline clip, not an extra offscreen layer. */
    val prefersAutoCompositing: Boolean get() = this is BottomClippedBackdrop || this is ResizingBackdrop

    /** Position of [coordinates] in this backdrop's coordinate space, falling back to window coordinates. */
    fun relativePositionOf(coordinates: LayoutCoordinates): Offset? =
        runCatching(coordinates::positionInWindow).getOrNull()

    fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)? = null
    )
}
