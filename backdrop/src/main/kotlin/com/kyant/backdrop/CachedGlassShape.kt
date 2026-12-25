package com.kyant.backdrop

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.internal.blur
import com.kyant.backdrop.internal.clipOutline
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * For large, fixed-radius glass surfaces. Reuses cached corner spandrel clip paths and small
 * alpha masks for border, highlight and shadow so the live backdrop and children can render
 * without a full-surface offscreen layer or full-size path mask upload. Keep one instance per
 * radius on the UI thread.
 */
class CachedGlassShape(val original: RoundedRectangle) : Shape by original {
    private val corners = CornerClip()
    private val border = Mask()
    private val highlight = Mask()
    private val shadow = Mask()

    // Kyant adjusts its control points until both dimensions reach four radii, even
    // though the curve meets the straight edge sooner. Leave two pixels for filtering.
    private fun extent(density: Density) = ceil(with(density) { original.cornerRadius.toPx() } * 2f).toInt() + 2

    internal fun fits(size: Size, density: Density): Boolean = size.minDimension >= 2 * extent(density) + 4

    /**
     * Whether the corners take the cached clip paths. Plain circular corners do not: the layer's own outline cuts them
     * without any mask, while the paths still cost one as large as the surface in every frame that draws its content.
     */
    internal fun clipsByPath(size: Size, density: Density): Boolean =
        original.style != RoundedCornerStyle.Circular && fits(size, density)

    internal fun applyCornerClip(
        canvas: Canvas,
        size: Size,
        density: Density,
        visibleHeightPx: Float? = null,
    ) {
        corners.prepare(density)
        corners.clip(canvas, size, visibleHeightPx)
    }

    /**
     * Clips content to the cached continuous corner spandrels without a full-size path mask upload.
     *
     * Note: when [clipsByPath] is true, the underlying layer stays [RectangleShape] so drawing is clipped
     * via canvas spandrels while pointer hit-testing still sees the rectangular bounds. Callers
     * that intercept taps over a dismissible scrim should also check [contains] on the down event.
     */
    fun clip(visibleHeightPxProvider: (() -> Float)? = null): Modifier =
        Modifier
            .graphicsLayer {
                clip = true
                shape = if (clipsByPath(size, this)) RectangleShape else original
            }
            .drawWithContent {
                if (clipsByPath(size, this)) {
                    val canvas = drawContext.canvas
                    canvas.save()
                    try {
                        applyCornerClip(canvas, size, this, visibleHeightPxProvider?.invoke())
                        drawContent()
                    } finally {
                        canvas.restore()
                    }
                } else {
                    drawContent()
                }
            }

    /**
     * Returns `true` when [point] (in local coordinates) lies inside the visible rounded outline.
     * Uses the cached single-corner scanline table when [fits] is true (zero per-tap allocation)
     * and falls back to exact outline sampling for smaller sizes.
     */
    fun contains(
        point: Offset,
        size: Size,
        density: Density,
        visibleHeightPx: Float? = null,
    ): Boolean {
        if (size.width <= 0f || size.height <= 0f) return false
        if (point.x < 0f || point.y < 0f || point.x > size.width || point.y > size.height) return false
        if (fits(size, density)) {
            corners.prepare(density)
            return corners.contains(point, size, visibleHeightPx)
        }
        val outline = original.createOutline(size, LayoutDirection.Ltr, density)
        if (outline is Outline.Rectangle) return true
        val probe = ImageBitmap(1, 1, ImageBitmapConfig.Argb8888)
        val canvas = Canvas(probe)
        canvas.translate(0.5f - point.x, 0.5f - point.y)
        canvas.drawOutline(outline, Paint().apply { color = Color.White; isAntiAlias = true })
        val pixel = IntArray(1)
        probe.readPixels(pixel)
        return (pixel[0] ushr 24) >= 128
    }

    /** Draws the cached hairline inside the corner-clipped surface using source-over blending. */
    fun foreground(hairline: Color): Modifier {
        if (hairline == Color.Unspecified) return Modifier
        return Modifier.drawWithCache {
            val line = ceil(1.dp.toPx())
            val tint = Paint().apply { color = hairline }
            val masked = fits(size, this)
            if (masked) {
                border.prepare(this, Kind.Border, stroke = 2 * line)
            }
            onDrawWithContent {
                drawContent()
                if (masked) {
                    border.draw(drawContext.canvas, size, tint)
                } else {
                    tint.style = PaintingStyle.Stroke
                    tint.strokeWidth = line * 2
                    drawContext.canvas.drawOutline(original.createOutline(size, layoutDirection, this), tint)
                }
            }
        }
    }

    // Resolve density before GraphicsLayer.record. During recording the nested canvas
    // uses its parent DrawScope as the density provider.
    internal fun prepareHighlight(
        size: Size,
        density: Density,
        paint: Paint,
        blur: Float,
    ): ((Canvas) -> Unit)? {
        if (!fits(size, density)) return null
        highlight.prepare(density, Kind.Highlight, stroke = paint.strokeWidth, blur = blur)
        // The alpha image supplies coverage. Keep Backdrop's live directional shader and tint.
        paint.blur(0f)
        return { canvas ->
            paint.style = PaintingStyle.Fill
            highlight.draw(canvas, size, paint)
            paint.style = PaintingStyle.Stroke
        }
    }

    internal fun prepareShadow(
        size: Size,
        density: Density,
        paint: Paint,
        radius: Float,
        x: Float,
        y: Float,
    ): ((Canvas) -> Unit)? {
        val pad = ceil(2 * radius + max(abs(x), abs(y))).toInt()
        if (size.minDimension < 2 * (extent(density) + pad) + 4 || pad > 128) return null
        shadow.prepare(density, Kind.Shadow, blur = radius, dx = x, dy = y, pad = pad)
        paint.blur(0f)
        return { canvas -> shadow.draw(canvas, size, paint) }
    }

    private enum class Kind { Border, Highlight, Shadow }

    private inner class CornerClip {
        private var density = 0f
        private var tile = 0
        private lateinit var topLeft: Path
        private lateinit var topRight: Path
        private lateinit var bottomLeft: Path
        private lateinit var bottomRight: Path
        private lateinit var cornerInsetX: IntArray

        fun prepare(scale: Density) {
            if (density == scale.density && this::topLeft.isInitialized) return
            density = scale.density
            tile = extent(scale)
            val side = (tile * 2 + 4).toFloat()
            val outline = original.createOutline(Size(side, side), LayoutDirection.Ltr, scale)
            val outlinePath = when (outline) {
                is Outline.Generic -> outline.path
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
            }
            val t = tile.toFloat()
            topLeft = spandrel(outlinePath, Rect(0f, 0f, t, t), Offset.Zero)
            topRight = spandrel(outlinePath, Rect(side - t, 0f, side, t), Offset(-(side - t), 0f))
            bottomLeft = spandrel(outlinePath, Rect(0f, side - t, t, side), Offset(0f, -(side - t)))
            bottomRight = spandrel(
                outlinePath,
                Rect(side - t, side - t, side, side),
                Offset(-(side - t), -(side - t)),
            )
            // Sample the symmetric top-left corner once per density for O(1) curved hit-testing.
            val cornerBitmap = ImageBitmap(tile, tile, ImageBitmapConfig.Argb8888)
            Canvas(cornerBitmap).drawOutline(
                outline,
                Paint().apply {
                    color = Color.White
                    isAntiAlias = true
                },
            )
            val pixels = IntArray(tile * tile)
            cornerBitmap.readPixels(pixels)
            val insets = IntArray(tile)
            for (y in 0 until tile) {
                val rowOffset = y * tile
                var inset = tile
                for (x in 0 until tile) {
                    if ((pixels[rowOffset + x] ushr 24) >= 128) {
                        inset = x
                        break
                    }
                }
                insets[y] = inset
            }
            cornerInsetX = insets
        }

        fun contains(point: Offset, size: Size, visibleHeightPx: Float?): Boolean {
            val t = tile.toFloat()
            val checkBottom = visibleHeightPx == null || visibleHeightPx > size.height - t - 4f
            val dy = when {
                point.y < t -> point.y
                checkBottom && point.y > size.height - t -> size.height - point.y
                else -> return true
            }
            val dx = when {
                point.x < t -> point.x
                point.x > size.width - t -> size.width - point.x
                else -> return true
            }
            val row = dy.toInt().coerceIn(0, tile - 1)
            return dx >= cornerInsetX[row]
        }

        private fun spandrel(outlinePath: Path, cornerRect: Rect, shift: Offset): Path {
            val rectPath = Path().apply { addRect(cornerRect) }
            return Path.combine(PathOperation.Difference, rectPath, outlinePath).apply {
                if (shift != Offset.Zero) translate(shift)
            }
        }

        fun clip(canvas: Canvas, size: Size, visibleHeightPx: Float?) {
            val t = tile.toFloat()
            val rightX = size.width - t
            canvas.clipPath(topLeft, ClipOp.Difference)
            canvas.translate(rightX, 0f)
            canvas.clipPath(topRight, ClipOp.Difference)
            canvas.translate(-rightX, 0f)
            if (visibleHeightPx == null || visibleHeightPx > size.height - t - 4f) {
                val bottomY = size.height - t
                canvas.translate(0f, bottomY)
                canvas.clipPath(bottomLeft, ClipOp.Difference)
                canvas.translate(rightX, 0f)
                canvas.clipPath(bottomRight, ClipOp.Difference)
                canvas.translate(-rightX, -bottomY)
            }
        }
    }

    // Single-entry per pass. A density or tuning change replaces the old coverage bitmap.
    private inner class Mask {
        private var density = 0f
        private var stroke = 0f
        private var blur = 0f
        private var dx = 0f
        private var dy = 0f
        private var padding = 0
        private var tile = 0
        private lateinit var image: ImageBitmap

        fun prepare(
            scale: Density,
            kind: Kind,
            stroke: Float = 0f,
            blur: Float = 0f,
            dx: Float = 0f,
            dy: Float = 0f,
            pad: Int = 0,
        ) {
            if (density == scale.density && this.stroke == stroke && this.blur == blur &&
                this.dx == dx && this.dy == dy && this::image.isInitialized
            ) return
            density = scale.density
            this.stroke = stroke
            this.blur = blur
            this.dx = dx
            this.dy = dy
            padding = pad
            tile = extent(scale) + pad * 2
            val side = tile * 2 + 4
            val extent = (side - 2 * pad).toFloat()
            val outline = original.createOutline(Size(extent, extent), LayoutDirection.Ltr, scale)
            image = ImageBitmap(side, side, ImageBitmapConfig.Alpha8)
            val canvas = Canvas(image)
            val paint = Paint().apply { color = Color.White }
            if (stroke > 0f) {
                paint.style = PaintingStyle.Stroke
                paint.strokeWidth = stroke
            }
            if (kind == Kind.Highlight) {
                canvas.clipOutline(outline, if (outline is Outline.Rounded) Path() else null)
            }
            if (blur > 0f) paint.blur(blur)
            canvas.translate(pad + dx, pad + dy)
            canvas.drawOutline(outline, paint)
            if (kind == Kind.Shadow) {
                canvas.translate(-dx, -dy)
                paint.blur(0f)
                paint.blendMode = BlendMode.Clear
                canvas.drawOutline(outline, paint)
            }
        }

        fun draw(canvas: Canvas, size: Size, paint: Paint) {
            val w = size.width.roundToInt() + 2 * padding
            val h = size.height.roundToInt() + 2 * padding
            // Sample the four corners 1:1 and stretch only the constant straight edges.
            for (row in 0..2) {
                for (col in 0..2) {
                    if (row == 1 && col == 1) continue
                    val left = if (col == 2) w - tile else col * tile
                    val top = if (row == 2) h - tile else row * tile
                    canvas.drawImageRect(
                        image,
                        IntOffset(if (col == 2) tile + 4 else col * tile, if (row == 2) tile + 4 else row * tile),
                        IntSize(if (col == 1) 4 else tile, if (row == 1) 4 else tile),
                        IntOffset(left - padding, top - padding),
                        IntSize(if (col == 1) w - 2 * tile else tile, if (row == 1) h - 2 * tile else tile),
                        paint,
                    )
                }
            }
        }
    }
}
