package com.kyant.backdrop.shadow

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.internal.RecordKey
import com.kyant.backdrop.internal.ShapeProvider
import com.kyant.backdrop.internal.blur
import kotlin.math.ceil

internal class ShadowElement(
    val shapeProvider: ShapeProvider,
    val shadow: () -> Shadow?
) : ModifierNodeElement<ShadowNode>() {

    override fun create(): ShadowNode {
        return ShadowNode(shapeProvider, shadow)
    }

    override fun update(node: ShadowNode) {
        node.shapeProvider = shapeProvider
        node.shadow = shadow
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "shadow"
        properties["shapeProvider"] = shapeProvider
        properties["shadow"] = shadow
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShadowElement) return false

        if (shapeProvider != other.shapeProvider) return false
        if (shadow != other.shadow) return false

        return true
    }

    override fun hashCode(): Int {
        var result = shapeProvider.hashCode()
        result = 31 * result + shadow.hashCode()
        return result
    }
}

internal class ShadowNode(
    var shapeProvider: ShapeProvider,
    var shadow: () -> Shadow?
) : DrawModifierNode, Modifier.Node() {

    override val shouldAutoInvalidate: Boolean = false

    private var shadowLayer: GraphicsLayer? = null
    private var prevRecordKey: RecordKey? = null

    private val paint = Paint()
    private var clipPath: Path? = null

    override fun ContentDrawScope.draw() {
        val shadow = shadow() ?: return drawContent()
        if (shadow.isUnbuffered) {
            val outline = shapeProvider.shape.createOutline(size, layoutDirection, this)
            if (outline is Outline.Rounded) {
                drawInPlace(shadow, outline)
                return drawContent()
            }
        }

        val shadowLayer = shadowLayer
        if (shadowLayer != null) {
            val size = size
            val density: Density = this
            val layoutDirection = layoutDirection

            val radius = shadow.radius.toPx()
            val offsetX = shadow.offset.x.toPx()
            val offsetY = shadow.offset.y.toPx()
            val shadowSize = IntSize(
                ceil(size.width + radius * 4f + offsetX).toInt(),
                ceil(size.height + radius * 4f + offsetY).toInt()
            )

            shadowLayer.alpha = shadow.alpha
            shadowLayer.blendMode = shadow.blendMode

            val recordKey = RecordKey(
                size,
                density.density,
                layoutDirection,
                shapeProvider.innerShape,
                if (shadow.alpha == 1f) shadow else shadow.copy(alpha = 1f)
            )
            if (recordKey != prevRecordKey) {
                prevRecordKey = recordKey

                val outline = shapeProvider.shape.createOutline(size, layoutDirection, density)

                configurePaint(shadow)

                val cachedShadow = (shapeProvider.innerShape as? CachedGlassShape)?.prepareShadow(
                    size, density, paint, radius, offsetX, offsetY,
                )
                // The cached tiles already have their centres cut out. Only the path fallback
                // needs a separate surface to keep its Clear operation off the artwork.
                shadowLayer.compositingStrategy = if (cachedShadow != null) {
                    CompositingStrategy.Auto
                } else {
                    CompositingStrategy.Offscreen
                }
                shadowLayer.record(shadowSize) {
                    if (cachedShadow != null) {
                        translate(radius * 2f, radius * 2f) { cachedShadow(drawContext.canvas) }
                        return@record
                    }
                    translate(radius * 2f + offsetX, radius * 2f + offsetY) {
                        val canvas = drawContext.canvas
                        canvas.drawOutline(outline, paint)
                        canvas.translate(-offsetX, -offsetY)
                        canvas.drawOutline(outline, ShadowMaskPaint)
                        canvas.translate(offsetX, offsetY)
                    }
                }
            }

            translate(-radius * 2f, -radius * 2f) {
                drawLayer(shadowLayer)
            }
        }

        drawContent()
    }

    override fun onAttach() {
        val graphicsContext = requireGraphicsContext()
        shadowLayer =
            graphicsContext.createGraphicsLayer().apply {
                compositingStrategy = CompositingStrategy.Offscreen
            }
    }

    override fun onDetach() {
        val graphicsContext = requireGraphicsContext()
        shadowLayer?.let { layer ->
            graphicsContext.releaseGraphicsLayer(layer)
            shadowLayer = null
        }
        prevRecordKey = null
        clipPath = null
    }

    private fun DrawScope.drawInPlace(shadow: Shadow, outline: Outline.Rounded) {
        val inside = clipPath?.apply { rewind() } ?: Path().also { clipPath = it }
        inside.addRoundRect(outline.roundRect)
        configurePaint(shadow)
        paint.alpha = shadow.color.alpha * shadow.alpha
        paint.blendMode = shadow.blendMode
        val canvas = drawContext.canvas
        canvas.save()
        canvas.clipPath(inside, ClipOp.Difference)
        canvas.translate(shadow.offset.x.toPx(), shadow.offset.y.toPx())
        canvas.drawOutline(outline, paint)
        canvas.restore()
        paint.blendMode = DrawScope.DefaultBlendMode
        // The buffered path skips recording while its key stays the same.
        prevRecordKey = null
    }

    private fun DrawScope.configurePaint(shadow: Shadow) {
        paint.color = shadow.color
        paint.blur(shadow.radius.toPx())
    }
}

private val ShadowMaskPaint = Paint().apply {
    blendMode = BlendMode.Clear
}
