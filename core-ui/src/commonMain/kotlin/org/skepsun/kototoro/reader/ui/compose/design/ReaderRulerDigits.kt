package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.tan

// Base em size in dp for Oxanium (wght 375, ~23.8 dp cap height inside the 48 dp glass capsule).
internal const val RulerBaseFontSizeDp = 34.5f

// Exact cap height ratio from oxanium_digits.ttf OS/2 table (690 / 1000 UPM).
private const val OxaniumCapHeightRatio = 0.690f
internal const val RulerCapHeightDp = RulerBaseFontSizeDp * OxaniumCapHeightRatio

// Exact tabular advance widths (0.578 em for all digits 0..9) from oxanium_digits.ttf, used as pure layout fallback.
internal val DefaultRulerDigitAdvancesDp = FloatArray(10) { 0.578f * RulerBaseFontSizeDp }

// Nominal single-digit reference width in dp.
internal const val RulerDigitWidth = 19.9f

// Subtle inter-digit tracking (in unscaled dp); Oxanium already includes generous sidebearings.
internal const val RulerDigitTrackingDp = 0.4f

// Zero-inflection cylindrical optical dome parameters:
//   scaleY(t) = cos(CylinderPhiMax * t)^CylinderPower
// Because CylinderPower = 1.45, the visual slope cos^(p-1)(phi) * sin(phi) increases monotonically
// up to phi = 56 deg (t = 0.83), keeping 11/12/13/14/15 tangent to one unbroken convex arc.
private const val CylinderPhiMax = 1.18f // ~67.6 deg at the outer glass rim
private const val CylinderPower = 1.45f
private const val CylinderForeshortenPower = 0.35f

@Immutable
internal class RulerDigitFace(
    val glyphs: List<TextLayoutResult>,
    val advancesDp: FloatArray,
    val capCenterOffsetPx: Float,
    val density: Float,
) {
    fun advanceDp(digit: Char): Float = advancesDp[digit.digitToInt()]
    fun glyph(digit: Char): TextLayoutResult = glyphs[digit.digitToInt()]
}

@Composable
internal fun rememberRulerDigitFace(
    fontFamily: FontFamily = rememberRulerFontFamily(),
    fontWeight: FontWeight = FontWeight.Normal,
): RulerDigitFace {
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val density = LocalDensity.current
    return remember(measurer, density.density, fontFamily, fontWeight) {
        // Measure at a density-exact em size independent of system fontScale so the center numeral
        // never overflows the 48 dp glass rim.
        val fixedDensity = Density(density.density, fontScale = 1f)
        val style = TextStyle(
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = with(fixedDensity) { RulerBaseFontSizeDp.dp.toSp() },
        )
        val glyphs = List(10) { digit ->
            measurer.measure(
                text = digit.toString(),
                style = style,
                maxLines = 1,
                softWrap = false,
                density = fixedDensity,
            )
        }
        val advancesDp = FloatArray(10) { digit ->
            glyphs[digit].size.width / density.density
        }
        val baseFontSizePx = RulerBaseFontSizeDp * density.density
        val capCenterOffsetPx = glyphs[0].firstBaseline - baseFontSizePx * OxaniumCapHeightRatio * 0.5f
        RulerDigitFace(
            glyphs = glyphs,
            advancesDp = advancesDp,
            capCenterOffsetPx = capCenterOffsetPx,
            density = density.density,
        )
    }
}

/**
 * Exact, zero-inflection cylindrical optical projection evaluated at any horizontal screen offset [screenXdp]
 * from the center of the glass lens. Every digit across all visible labels shares this single continuous surface,
 * so top and bottom edges line up along one unbroken curved arc from edge to edge.
 */
internal data class RulerDigitOptics(
    val scaleY: Float,
    val scaleX: Float,
    val perspectivePerDp: Float,
    val alpha: Float,
)

internal fun evaluateRulerOptics(
    screenXdp: Float,
    lensRadiusDp: Float,
    fitScale: Float = 1f,
): RulerDigitOptics {
    val r = lensRadiusDp.coerceAtLeast(1f)
    val t = (screenXdp / r).coerceIn(-0.98f, 0.98f)
    val absT = abs(t)
    val phi = CylinderPhiMax * t
    val c = cos(phi).coerceAtLeast(0.18f)
    val scaleY = c.pow(CylinderPower) * fitScale
    // Gentle physical foreshortening along the cylinder without squeezing digits into slivers.
    val scaleX = scaleY * c.pow(CylinderForeshortenPower)
    // Exact analytical derivative: -d/dx ln(cos(phiMax * x / r)^p) = (p * phiMax / r) * tan(phi).
    val perspectivePerDp = (CylinderPower * CylinderPhiMax / r) * tan(phi)
    // Smooth depth dimming matching the curved surface plus gentle optical fade at the outer rim.
    val depthAlpha = 0.28f + 0.72f * c.pow(1.55f)
    val rimFade = (1f - ((absT - 0.85f) / 0.18f).coerceIn(0f, 1f))
    val alpha = (depthAlpha * (0.25f + 0.75f * rimFade)).coerceIn(0f, 1f)
    return RulerDigitOptics(
        scaleY = scaleY,
        scaleX = scaleX,
        perspectivePerDp = perspectivePerDp,
        alpha = alpha,
    )
}

internal fun naturalLabelWidthDp(label: String, advancesDp: FloatArray): Float {
    var width = 0f
    for (i in label.indices) {
        width += advancesDp[label[i].digitToInt()]
        if (i < label.lastIndex) width += RulerDigitTrackingDp
    }
    return width
}

/**
 * Walks outward from [innerEdgeDp] along the curved cylinder to compute a label's exact rendered width
 * on screen. Because [readerRulerLayout] and [drawRulerLabel] share this geometry, consecutive gaps
 * compress monotonically with the curve instead of drifting apart on narrow labels like 11 or 15.
 */
internal fun measureCurvedLabelFromEdge(
    label: String,
    advancesDp: FloatArray,
    innerEdgeDp: Float,
    side: Int,
    lensRadiusDp: Float,
    fitScale: Float,
): Float {
    var cursor = innerEdgeDp
    val count = label.length
    for (step in 0 until count) {
        val i = if (side < 0) count - 1 - step else step
        val raw = advancesDp[label[i].digitToInt()] + if (step < count - 1) RulerDigitTrackingDp else 0f
        val estScale = evaluateRulerOptics(cursor, lensRadiusDp, fitScale).scaleX
        val mid = cursor + raw * estScale * 0.5f
        val localScale = evaluateRulerOptics(mid, lensRadiusDp, fitScale).scaleX
        cursor += raw * localScale
    }
    return cursor - innerEdgeDp
}

/** Measures a label centered symmetrically at x = 0 on the cylinder. */
internal fun measureCurvedCenterLabelWidth(
    label: String,
    advancesDp: FloatArray,
    lensRadiusDp: Float,
    fitScale: Float,
): Float {
    val count = label.length
    val baseWidths = FloatArray(count) { i ->
        (advancesDp[label[i].digitToInt()] + if (i < count - 1) RulerDigitTrackingDp else 0f) * fitScale
    }
    var estTotal = 0f
    for (w in baseWidths) estTotal += w
    var cursor = -estTotal / 2f
    var refined = 0f
    for (i in 0 until count) {
        val mid = cursor + baseWidths[i] * 0.5f
        val scale = evaluateRulerOptics(mid, lensRadiusDp, fitScale).scaleX
        val raw = advancesDp[label[i].digitToInt()] + if (i < count - 1) RulerDigitTrackingDp else 0f
        val w = raw * scale
        cursor += baseWidths[i]
        refined += w
    }
    return refined
}

internal fun DrawScope.drawRulerLabel(
    label: String,
    face: RulerDigitFace,
    labelCenterDp: Float,
    lensRadiusDp: Float,
    fitScale: Float,
    reveal: Float,
    ink: Color,
    contrastShade: Color,
    projection: Matrix,
    widthScratch: FloatArray,
    vertical: Boolean = false,
) {
    if (label.isEmpty()) return
    // Delay numeral fade-in until the morphing tick clears so the two never draw over each other.
    val stagedReveal = ((reveal - 0.22f) / 0.78f).coerceIn(0f, 1f)
    if (stagedReveal <= 0f) return
    val revealAlpha = stagedReveal * stagedReveal * (3f - 2f * stagedReveal)

    val count = label.length
    val baseOptics = evaluateRulerOptics(labelCenterDp, lensRadiusDp, fitScale)
    // A vertical cylinder bends the entire row around its horizontal axis. Keep digits upright
    // and in reading order, with the same depth and perspective across each page number.
    if (vertical) {
        val alpha = baseOptics.alpha * revealAlpha
        val shadow = Shadow(
            contrastShade.copy(alpha = 0.36f * alpha), Offset(0f, 0.45f * face.density), 2f * face.density,
        )
        projection.reset()
        projection[0, 0] = baseOptics.scaleY
        projection[1, 1] = baseOptics.scaleX
        projection[1, 3] = baseOptics.perspectivePerDp * baseOptics.scaleX / face.density
        withTransform({
            translate(center.x, center.y + labelCenterDp * face.density)
            transform(projection)
        }) {
            var left = -naturalLabelWidthDp(label, face.advancesDp) * face.density / 2f
            for (digit in label) {
                drawText(
                    textLayoutResult = face.glyph(digit),
                    color = ink.copy(alpha = alpha),
                    topLeft = Offset(left, -face.capCenterOffsetPx),
                    shadow = shadow,
                )
                left += (face.advanceDp(digit) + RulerDigitTrackingDp) * face.density
            }
        }
        return
    }
    val widths = if (count <= widthScratch.size) widthScratch else FloatArray(count)
    // Pass 1: estimate per-digit spans at the label center.
    var estTotal = 0f
    for (i in 0 until count) {
        val raw = face.advanceDp(label[i]) + if (i < count - 1) RulerDigitTrackingDp else 0f
        widths[i] = raw * baseOptics.scaleX
        estTotal += widths[i]
    }
    // Pass 2: refine each digit's span at its exact curved coordinate on the cylinder.
    var cursor = labelCenterDp - estTotal / 2f
    var refinedTotal = 0f
    for (i in 0 until count) {
        val approxX = cursor + widths[i] * 0.5f
        val localOptics = evaluateRulerOptics(approxX, lensRadiusDp, fitScale)
        val raw = face.advanceDp(label[i]) + if (i < count - 1) RulerDigitTrackingDp else 0f
        widths[i] = raw * localOptics.scaleX
        cursor += widths[i]
        refinedTotal += widths[i]
    }

    val shadowOffsetY = 0.45f * face.density
    val shadowBlur = 2.0f * face.density

    var drawCursor = labelCenterDp - refinedTotal / 2f
    for (i in 0 until count) {
        val ch = label[i]
        val glyph = face.glyph(ch)
        val advSpan = face.advanceDp(ch)
        val fullSpan = advSpan + if (i < count - 1) RulerDigitTrackingDp else 0f
        val cellWidth = widths[i]
        val digitCenterDp = drawCursor + cellWidth * (advSpan / fullSpan) * 0.5f
        drawCursor += cellWidth

        val optics = evaluateRulerOptics(digitCenterDp, lensRadiusDp, fitScale)
        val alpha = (optics.alpha * revealAlpha).coerceIn(0f, 1f)
        if (alpha <= 0.01f) continue

        projection.reset()
        projection[0, 0] = optics.scaleX
        projection[1, 1] = optics.scaleY
        projection[0, 3] = optics.perspectivePerDp * optics.scaleX / face.density

        val screenX = center.x + digitCenterDp * face.density
        val digitShadow = Shadow(
            color = contrastShade.copy(alpha = 0.36f * alpha),
            offset = Offset(0f, shadowOffsetY),
            blurRadius = shadowBlur,
        )
        withTransform({
            translate(screenX, center.y)
            transform(projection)
        }) {
            drawText(
                textLayoutResult = glyph,
                color = ink.copy(alpha = alpha),
                topLeft = Offset(-glyph.size.width / 2f, -face.capCenterOffsetPx),
                shadow = digitShadow,
            )
        }
    }
}
