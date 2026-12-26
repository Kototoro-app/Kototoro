package com.kyant.backdrop.highlight

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.isSimple
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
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
import androidx.compose.ui.util.fastCoerceAtLeast
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.fastCoerceIn
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.RuntimeShaderCacheImpl
import com.kyant.backdrop.internal.RecordKey
import com.kyant.backdrop.internal.ShapeProvider
import com.kyant.backdrop.internal.blur
import com.kyant.backdrop.internal.clipOutline
import com.kyant.backdrop.internal.setRuntimeShader
import com.kyant.backdrop.isRuntimeShaderSupported
import kotlin.math.ceil
import kotlin.math.exp

internal class HighlightElement(
    val shapeProvider: ShapeProvider,
    val highlight: () -> Highlight?
) : ModifierNodeElement<HighlightNode>() {

    override fun create(): HighlightNode {
        return HighlightNode(shapeProvider, highlight)
    }

    override fun update(node: HighlightNode) {
        node.shapeProvider = shapeProvider
        node.highlight = highlight
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "highlight"
        properties["shapeProvider"] = shapeProvider
        properties["highlight"] = highlight
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HighlightElement) return false

        if (shapeProvider != other.shapeProvider) return false
        if (highlight != other.highlight) return false

        return true
    }

    override fun hashCode(): Int {
        var result = shapeProvider.hashCode()
        result = 31 * result + highlight.hashCode()
        return result
    }
}

internal class HighlightNode(
    var shapeProvider: ShapeProvider,
    var highlight: () -> Highlight?
) : DrawModifierNode, Modifier.Node() {

    override val shouldAutoInvalidate: Boolean = false

    private var highlightLayer: GraphicsLayer? = null

    private val paint =
        Paint().apply {
            style = PaintingStyle.Stroke
        }
    private var clipPath: Path? = null

    private val runtimeShaderCache = RuntimeShaderCacheImpl()

    private var prevStyle: HighlightStyle? = null
    private var prevRecordKey: RecordKey? = null

    override fun ContentDrawScope.draw() {
        val highlight = highlight()
        if (highlight == null || highlight.width.value <= 0f) {
            return drawContent()
        }

        drawContent()

        if (highlight.isUnbuffered) {
            val outline = shapeProvider.shape.createOutline(size, layoutDirection, this)
            if (outline is Outline.Rounded && outline.roundRect.isSimple) {
                return drawInPlace(highlight, outline.roundRect)
            }
        }

        val highlightLayer = highlightLayer
        if (highlightLayer != null) {
            val size = size
            val density: Density = this
            val layoutDirection = layoutDirection

            val safeSize =
                IntSize(
                    ceil(size.width).toInt() + 2,
                    ceil(size.height).toInt() + 2
                )

            highlightLayer.alpha = highlight.alpha

            val recordKey = RecordKey(
                size,
                density.density,
                layoutDirection,
                shapeProvider.innerShape,
                if (highlight.alpha == 1f) highlight else highlight.copy(alpha = 1f)
            )
            if (recordKey != prevRecordKey) {
                prevRecordKey = recordKey

                val outline = shapeProvider.shape.createOutline(size, layoutDirection, density)
                val clipPath =
                    if (outline is Outline.Rounded) {
                        clipPath ?: Path().also { clipPath = it }
                    } else {
                        null
                    }

                configurePaint(highlight)

                val cachedHighlight = (shapeProvider.innerShape as? CachedGlassShape)?.prepareHighlight(
                    size, density, paint, highlight.blurRadius.toPx(),
                )
                // The tiles never overlap. Apply the rim blend to them individually so the
                // layer can replay its drawing commands without a panel-sized buffer.
                val tiled = cachedHighlight != null && (highlight.style.blendMode == BlendMode.Plus ||
                    highlight.style.blendMode == BlendMode.SrcOver)
                highlightLayer.compositingStrategy = if (tiled) {
                    CompositingStrategy.ModulateAlpha
                } else {
                    CompositingStrategy.Auto
                }
                highlightLayer.blendMode = if (tiled) BlendMode.SrcOver else highlight.style.blendMode
                paint.blendMode = if (tiled) highlight.style.blendMode else BlendMode.SrcOver
                highlightLayer.record(safeSize) {
                    translate(1f, 1f) {
                        val canvas = drawContext.canvas
                        if (cachedHighlight != null) {
                            cachedHighlight(canvas)
                            return@translate
                        }
                        canvas.save()
                        canvas.clipOutline(outline, clipPath)
                        canvas.drawOutline(outline, paint)
                        canvas.restore()
                    }
                }
            }

            translate(-1f, -1f) {
                drawLayer(highlightLayer)
            }
        }
    }

    override fun onAttach() {
        val graphicsContext = requireGraphicsContext()
        highlightLayer = graphicsContext.createGraphicsLayer()
    }

    override fun onDetach() {
        val graphicsContext = requireGraphicsContext()
        highlightLayer?.let { layer ->
            graphicsContext.releaseGraphicsLayer(layer)
            highlightLayer = null
        }
        clipPath = null
        runtimeShaderCache.clear()
        prevStyle = null
        prevRecordKey = null
    }

    /**
     * The blurred rim as a few plain strokes, each one pixel deeper than the one before. A blurred stroke needs a mask
     * and its blend mode a buffer, both as large as the surface and both made again for every new size.
     */
    private fun DrawScope.drawInPlace(highlight: Highlight, roundRect: RoundRect) {
        configurePaint(highlight)
        val depth = paint.strokeWidth / 2f
        val sigma = blurSigma(highlight.blurRadius.toPx())
        paint.blur(0f)
        paint.blendMode = highlight.style.blendMode
        val alpha = highlight.style.color.alpha * highlight.alpha
        val radius = roundRect.topLeftCornerRadius.x
        val canvas = drawContext.canvas
        val steps = rimSteps(depth, sigma).fastCoerceAtMost((size.minDimension / 2f).toInt())
        for (step in 1..steps) {
            val inner = if (step == steps) 0f else rimCoverage(step + 0.5f, depth, sigma)
            paint.alpha = alpha * (rimCoverage(step - 0.5f, depth, sigma) - inner)
            paint.strokeWidth = step.toFloat()
            val inset = step / 2f
            val corner = (radius - inset).fastCoerceAtLeast(0f)
            canvas.drawRoundRect(
                roundRect.left + inset, roundRect.top + inset, roundRect.right - inset, roundRect.bottom - inset,
                corner, corner, paint,
            )
        }
        // The buffered path skips recording while its key stays the same.
        prevRecordKey = null
    }

    private fun DrawScope.configurePaint(highlight: Highlight) {
        paint.color = highlight.style.color
        paint.strokeWidth = ceil(highlight.width.toPx().fastCoerceAtMost(size.minDimension / 2f)) * 2f
        paint.blur(highlight.blurRadius.toPx())
        if (isRuntimeShaderSupported()) {
            val shader =
                with(highlight.style) {
                    createShader(
                        shape = shapeProvider.shape,
                        runtimeShaderCache = runtimeShaderCache
                    )
                }
            paint.setRuntimeShader(shader)
        }
    }
}

/** How Skia reads a blur radius. */
private fun blurSigma(radius: Float): Float = if (radius > 0f) 0.57735f * radius + 0.5f else 0f

/** Pixels from the edge until the rim has faded out. */
internal fun rimSteps(depth: Float, sigma: Float): Int = ceil(depth + 2f * sigma).toInt()

/** Coverage at [distance] from the edge of a stroke that reaches [depth] inwards, blurred by [sigma]. */
internal fun rimCoverage(distance: Float, depth: Float, sigma: Float): Float =
    // The logistic curve stays within 0.01 of the normal distribution.
    if (sigma <= 0f) (depth - distance + 0.5f).fastCoerceIn(0f, 1f) else 1f / (1f + exp(1.702f * (distance - depth) / sigma))
