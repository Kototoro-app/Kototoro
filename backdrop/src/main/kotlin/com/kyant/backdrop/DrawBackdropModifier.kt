package com.kyant.backdrop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightElement
import com.kyant.backdrop.internal.ShapeProvider
import com.kyant.backdrop.internal.recordLayer
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.InnerShadowElement
import com.kyant.backdrop.shadow.Shadow
import com.kyant.backdrop.shadow.ShadowElement
import kotlin.math.ceil

private val DefaultHighlight = { Highlight.Default }
private val DefaultShadow = { Shadow.Default }
private val DefaultOnDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit = { it() }

fun Modifier.drawPlainBackdrop(
    backdrop: Backdrop,
    shape: () -> Shape,
    effects: BackdropEffectScope.() -> Unit,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    onDrawBehind: (DrawScope.() -> Unit)? = null,
    onDrawBackdrop: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit = DefaultOnDrawBackdrop,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    onDrawFront: (DrawScope.() -> Unit)? = null
): Modifier {
    val shapeProvider = ShapeProvider(shape)
    return this
        .then(
            if (layerBlock != null) {
                Modifier.graphicsLayer(layerBlock)
            } else {
                Modifier
            }
        )
        .then(
            DrawBackdropElement(
                backdrop = backdrop,
                shapeProvider = shapeProvider,
                effects = effects,
                layerBlock = layerBlock,
                exportedBackdrop = exportedBackdrop,
                onDrawBehind = onDrawBehind,
                onDrawBackdrop = onDrawBackdrop,
                onDrawSurface = onDrawSurface,
                onDrawFront = onDrawFront
            )
        )
}

fun Modifier.drawBackdrop(
    backdrop: Backdrop,
    shape: () -> Shape,
    effects: BackdropEffectScope.() -> Unit,
    highlight: (() -> Highlight?)? = DefaultHighlight,
    shadow: (() -> Shadow?)? = DefaultShadow,
    innerShadow: (() -> InnerShadow?)? = null,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    onDrawBehind: (DrawScope.() -> Unit)? = null,
    onDrawBackdrop: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit = DefaultOnDrawBackdrop,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    onDrawFront: (DrawScope.() -> Unit)? = null
): Modifier {
    val shapeProvider = ShapeProvider(shape)
    return this
        .then(
            if (layerBlock != null) {
                Modifier.graphicsLayer(layerBlock)
            } else {
                Modifier
            }
        )
        .then(
            if (innerShadow != null) {
                InnerShadowElement(
                    shapeProvider = shapeProvider,
                    shadow = innerShadow
                )
            } else {
                Modifier
            }
        )
        .then(
            if (shadow != null) {
                ShadowElement(
                    shapeProvider = shapeProvider,
                    shadow = shadow
                )
            } else {
                Modifier
            }
        )
        .then(
            if (highlight != null) {
                HighlightElement(
                    shapeProvider = shapeProvider,
                    highlight = highlight
                )
            } else {
                Modifier
            }
        )
        .then(
            DrawBackdropElement(
                backdrop = backdrop,
                shapeProvider = shapeProvider,
                effects = effects,
                layerBlock = layerBlock,
                exportedBackdrop = exportedBackdrop,
                onDrawBehind = onDrawBehind,
                onDrawBackdrop = onDrawBackdrop,
                onDrawSurface = onDrawSurface,
                onDrawFront = onDrawFront
            )
        )
}

private class DrawBackdropElement(
    val backdrop: Backdrop,
    val shapeProvider: ShapeProvider,
    val effects: BackdropEffectScope.() -> Unit,
    val layerBlock: (GraphicsLayerScope.() -> Unit)?,
    val exportedBackdrop: LayerBackdrop?,
    val onDrawBehind: (DrawScope.() -> Unit)?,
    val onDrawBackdrop: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit,
    val onDrawSurface: (DrawScope.() -> Unit)?,
    val onDrawFront: (DrawScope.() -> Unit)?
) : ModifierNodeElement<DrawBackdropNode>() {

    override fun create(): DrawBackdropNode {
        return DrawBackdropNode(
            backdrop = backdrop,
            shapeProvider = shapeProvider,
            effects = effects,
            layerBlock = layerBlock,
            exportedBackdrop = exportedBackdrop,
            onDrawBehind = onDrawBehind,
            onDrawBackdrop = onDrawBackdrop,
            onDrawSurface = onDrawSurface,
            onDrawFront = onDrawFront
        )
    }

    override fun update(node: DrawBackdropNode) {
        node.backdrop = backdrop
        node.shapeProvider = shapeProvider
        node.effects = effects
        node.layerBlock = layerBlock
        if (node.exportedBackdrop != exportedBackdrop) {
            node.exportedBackdrop?.layerCoordinates = null
            node.exportedBackdrop = exportedBackdrop
        }
        node.onDrawBehind = onDrawBehind
        node.onDrawBackdrop = onDrawBackdrop
        node.onDrawSurface = onDrawSurface
        node.onDrawFront = onDrawFront
        node.invalidateDrawCache()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawBackdrop"
        properties["backdrop"] = backdrop
        properties["shapeProvider"] = shapeProvider
        properties["effects"] = effects
        properties["layerBlock"] = layerBlock
        properties["exportedBackdrop"] = exportedBackdrop
        properties["onDrawBehind"] = onDrawBehind
        properties["onDrawBackdrop"] = onDrawBackdrop
        properties["onDrawSurface"] = onDrawSurface
        properties["onDrawFront"] = onDrawFront
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawBackdropElement) return false

        if (backdrop != other.backdrop) return false
        if (shapeProvider != other.shapeProvider) return false
        if (effects != other.effects) return false
        if (layerBlock != other.layerBlock) return false
        if (exportedBackdrop != other.exportedBackdrop) return false
        if (onDrawBehind != other.onDrawBehind) return false
        if (onDrawBackdrop != other.onDrawBackdrop) return false
        if (onDrawSurface != other.onDrawSurface) return false
        if (onDrawFront != other.onDrawFront) return false

        return true
    }

    override fun hashCode(): Int {
        var result = backdrop.hashCode()
        result = 31 * result + shapeProvider.hashCode()
        result = 31 * result + effects.hashCode()
        result = 31 * result + (layerBlock?.hashCode() ?: 0)
        result = 31 * result + (exportedBackdrop?.hashCode() ?: 0)
        result = 31 * result + (onDrawBehind?.hashCode() ?: 0)
        result = 31 * result + onDrawBackdrop.hashCode()
        result = 31 * result + (onDrawSurface?.hashCode() ?: 0)
        result = 31 * result + (onDrawFront?.hashCode() ?: 0)
        return result
    }
}

private class DrawBackdropNode(
    backdrop: Backdrop,
    var shapeProvider: ShapeProvider,
    var effects: BackdropEffectScope.() -> Unit,
    var layerBlock: (GraphicsLayerScope.() -> Unit)?,
    var exportedBackdrop: LayerBackdrop?,
    var onDrawBehind: (DrawScope.() -> Unit)?,
    var onDrawBackdrop: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit,
    var onDrawSurface: (DrawScope.() -> Unit)?,
    var onDrawFront: (DrawScope.() -> Unit)?
) : LayoutModifierNode, DrawModifierNode, GlobalPositionAwareModifierNode, ObserverModifierNode, Modifier.Node() {

    // The placed layer observes this read and updates compositing when the source switches clipping modes.
    var backdrop by mutableStateOf(backdrop, referentialEqualityPolicy())

    private val effectScope =
        object : BackdropEffectScopeImpl() {

            override val shape: Shape get() {
                val shape = shapeProvider.innerShape
                return (shape as? CachedGlassShape)?.original ?: shape
            }
        }

    private var graphicsLayer: GraphicsLayer? = null

    private val layoutLayerBlock: GraphicsLayerScope.() -> Unit = {
        clip = true
        val cached = shapeProvider.innerShape as? CachedGlassShape
        shape = if (cached != null && cached.clipsByPath(size, this)) {
            androidx.compose.ui.graphics.RectangleShape
        } else {
            shapeProvider.shape
        }
        // Surfaces whose foreground uses ordinary source-over drawing only need the outline clip.
        compositingStrategy = if (backdrop.prefersAutoCompositing) {
            CompositingStrategy.Auto
        } else {
            CompositingStrategy.Offscreen
        }
    }

    private var layoutCoordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    // Kototoro patch -- geometry of the last published layoutCoordinates. The line above is
    // published unconditionally from onGloballyPositioned, which runs on every layout pass, and
    // neverEqualPolicy() means each of those publishes notifies the readers below; the window then
    // never stops invalidating (measured ~620 frames per idle 5s on an untouched screen, and ~35%
    // of all snapshot writes on that screen). The state exists so the draw pass can recompute the
    // inverse layer transform, so republish only when the geometry that transform consumes has
    // actually moved or resized. See backdrop/UPSTREAM.md.
    private var publishedPosition: Offset? = null
    private var publishedSize: IntSize? = null

    private var padding by mutableFloatStateOf(0f)

    // Kototoro patch -- the backdrop layer (blur + lens over everything behind the surface) is
    // re-rendered every frame while content scrolls underneath, and on the glass chrome that was
    // the dominant RenderThread/GPU cost. When an effect is present the layer is recorded at
    // BackdropQuality.inputScale and scaled back up; the blur hides the lost detail. Effects see a
    // matching density/size (BackdropEffectScopeImpl.update), so dp parameters are unchanged,
    // while the backdrop itself is still positioned with the real density. See backdrop/UPSTREAM.md.
    private var resolutionScale = 1f
    private val drawDensity = object : Density {
        override var density: Float = 1f
        override var fontScale: Float = 1f
    }

    private val recordBackdropBlock: (DrawScope.() -> Unit) = {
        val padding = padding
        val scale = resolutionScale

        // Run onDrawBackdrop in the full recording layer's coordinates (matching DrawScope.size,
        // including blur padding) so backdrop base fills cover the entire input texture regardless
        // of resolutionScale; translate and scale only the captured backdrop draw itself.
        onDrawBackdrop {
            // The receiver's canvas: onDrawBackdrop may record this draw into a layer of its own.
            val canvas = drawContext.canvas
            if (padding != 0f) {
                canvas.translate(padding, padding)
            }
            if (scale != 1f) {
                canvas.scale(1f / scale, 1f / scale)
            }
            try {
                with(backdrop) {
                    drawBackdrop(
                        density = if (scale != 1f) drawDensity else effectScope,
                        coordinates = layoutCoordinates,
                        layerBlock = layerBlock
                    )
                }
            } finally {
                if (scale != 1f) {
                    canvas.scale(scale, scale)
                }
                if (padding != 0f) {
                    canvas.translate(-padding, -padding)
                }
            }
        }
    }

    private val drawBackdropLayer: DrawScope.() -> Unit = {
        val layer = graphicsLayer
        if (layer != null) {
            val padding = padding
            val scale = resolutionScale

            val fullHeight = ceil(size.height / scale).toInt()
            val viewport = (backdrop as? BottomClippedBackdrop)?.visibleHeightPx
            // Keep the real shape for the lens. Only shorten the filtered input texture.
            // Leave one texture tile for filter taps below the viewport and grow in whole tiles.
            val height = if (viewport != null && viewport < size.height) {
                ((ceil(viewport / scale / 128f).toInt() + 1) * 128).coerceAtMost(fullHeight)
            } else fullHeight
            // The outline clip hides what the input covers beyond the surface.
            val largest = (backdrop as? ResizingBackdrop)?.largestSize ?: Size.Zero
            recordLayer(
                layer,
                size = IntSize(
                    ceil(maxOf(size.width, largest.width) / scale).toInt() + padding.toInt() * 2,
                    maxOf(height, ceil(largest.height / scale).toInt()) + padding.toInt() * 2
                ),
                block = recordBackdropBlock
            )

            layer.topLeft =
                if (padding != 0f) IntOffset(-(padding * scale).toInt(), -(padding * scale).toInt())
                else IntOffset.Zero
            layer.pivotOffset = Offset.Zero
            layer.scaleX = scale
            layer.scaleY = scale
            drawLayer(layer)
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(IntOffset.Zero, layerBlock = layoutLayerBlock)
        }
    }

    override fun ContentDrawScope.draw() {
        drawDensity.density = density
        drawDensity.fontScale = fontScale
        if (effectScope.update(this, resolutionScale)) {
            updateEffects()
        }

        val cached = shapeProvider.innerShape as? CachedGlassShape
        val clipCorners = cached != null && cached.clipsByPath(size, this)
        val visibleHeightPx = (backdrop as? BottomClippedBackdrop)?.visibleHeightPx
        if (clipCorners) {
            val canvas = drawContext.canvas
            canvas.save()
            try {
                cached.applyCornerClip(canvas, size, this, visibleHeightPx)
                onDrawBehind?.invoke(this)
                drawBackdropLayer()
                onDrawSurface?.invoke(this)
                drawContent()
                onDrawFront?.invoke(this)
            } finally {
                canvas.restore()
            }
        } else {
            onDrawBehind?.invoke(this)
            drawBackdropLayer()
            onDrawSurface?.invoke(this)
            drawContent()
            onDrawFront?.invoke(this)
        }

        exportedBackdrop?.graphicsLayer?.let { layer ->
            recordLayer(layer) {
                if (clipCorners) {
                    val canvas = drawContext.canvas
                    canvas.save()
                    try {
                        cached.applyCornerClip(canvas, size, this, visibleHeightPx)
                        onDrawBehind?.invoke(this)
                        drawBackdropLayer()
                        onDrawSurface?.invoke(this)
                        onDrawFront?.invoke(this)
                    } finally {
                        canvas.restore()
                    }
                } else {
                    onDrawBehind?.invoke(this)
                    drawBackdropLayer()
                    onDrawSurface?.invoke(this)
                    onDrawFront?.invoke(this)
                }
            }
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) {
            if (backdrop.isCoordinatesDependent) {
                val position = backdrop.relativePositionOf(coordinates)
                val size = coordinates.size
                // Geometry only, never the coordinates instance: with a shared-transition scope in
                // the tree, onGloballyPositioned alternates between the lookahead and the regular
                // LayoutCoordinates of the same node, so an instance check republishes forever even
                // while nothing moves.
                if (layoutCoordinates == null ||
                    publishedPosition != position ||
                    publishedSize != size
                ) {
                    publishedPosition = position
                    publishedSize = size
                    layoutCoordinates = coordinates
                }
            } else {
                if (layoutCoordinates != null) {
                    clearPublishedCoordinates()
                }
            }
            exportedBackdrop?.layerCoordinates = coordinates
        }
    }

    private fun clearPublishedCoordinates() {
        publishedPosition = null
        publishedSize = null
        layoutCoordinates = null
    }

    override fun onObservedReadsChanged() {
        invalidateDrawCache()
        // Kototoro patch -- a BackdropQuality change swaps the layer scale, which only the draw pass applies.
        invalidateDraw()
    }

    fun invalidateDrawCache() {
        observeEffects()
    }

    private fun observeEffects() {
        observeReads { updateEffects() }
    }

    private fun updateEffects() {
        if (!isRenderEffectSupported()) return

        effectScope.apply(effects)
        val wantedScale = if (effectScope.renderEffect != null) {
            1f / (BackdropQuality.inputScale * backdrop.effectInputScale).coerceIn(0.25f, 1f)
        } else {
            1f
        }
        if (wantedScale != resolutionScale) {
            // Effects were resolved against the other scale; resolve them again at the new one.
            effectScope.density = effectScope.density * resolutionScale / wantedScale
            if (effectScope.size.isSpecified) {
                effectScope.size = effectScope.size * (resolutionScale / wantedScale)
            }
            resolutionScale = wantedScale
            effectScope.apply(effects)
        }
        graphicsLayer?.renderEffect = effectScope.renderEffect
        padding = effectScope.padding
    }

    override fun onAttach() {
        val graphicsContext = requireGraphicsContext()
        graphicsLayer = graphicsContext.createGraphicsLayer()

        observeEffects()
    }

    override fun onDetach() {
        val graphicsContext = requireGraphicsContext()
        graphicsLayer?.let { layer ->
            graphicsContext.releaseGraphicsLayer(layer)
            graphicsLayer = null
        }

        effectScope.reset()
        resolutionScale = 1f
        clearPublishedCoordinates()
        exportedBackdrop?.layerCoordinates = null
    }
}
