package org.skepsun.kototoro.video.ui.compose

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class VideoSubtitleOverlayState(
    val text: String? = null,
    val fontSizeSp: Float = 18f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val fontFamily: SubtitleFontFamily = SubtitleFontFamily.Default,
    val textColor: Int = android.graphics.Color.WHITE,
    val borderColor: Int = android.graphics.Color.BLACK,
    val borderSize: Float = 8f,
    val backgroundColor: Int = 0x66000000,
    val backgroundStyle: SubtitleBackgroundStyle = SubtitleBackgroundStyle.Default,
    val backgroundCornerRadiusDp: Int = 10,
    val backgroundPaddingHorizontalDp: Int = 12,
    val backgroundPaddingVerticalDp: Int = 6,
    val alignX: Int = 1,
    val bottomPositionDp: Int = 80,
    val horizontalMarginDp: Int = 32,
    val edgeStyle: SubtitleEdgeStyle = SubtitleEdgeStyle.Default,
    val customFontPath: String? = null,
)

@Composable
internal fun VideoSubtitleOverlay(state: VideoSubtitleOverlayState) {
    val text = state.text ?: return
    val textAlign = when (state.alignX) {
        0 -> TextAlign.Start
        2 -> TextAlign.End
        else -> TextAlign.Center
    }
    val paddingHorizontal = state.backgroundPaddingHorizontalDp.dp
    val paddingVertical = state.backgroundPaddingVerticalDp.dp
    val cornerRadius = state.backgroundCornerRadiusDp.dp
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val fontFamily = remember(state.fontFamily, state.customFontPath) {
        state.fontFamily.toComposeFontFamily(state.customFontPath)
    }
    val fontWeight = if (state.bold) FontWeight.Bold else FontWeight.Normal
    val fontStyle = if (state.italic) FontStyle.Italic else FontStyle.Normal
    val textModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = state.horizontalMarginDp.dp)
        .padding(bottom = state.bottomPositionDp.dp)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // The background is its own layer so an outline drawn under the text stays above it.
        val backgroundModifier = textModifier
                .drawBehind {
                    // The padded area is exactly the room the background may use: the cue text is
                    // inset by the same padding, so hugging pills stay inside this node.
                    val insetX = paddingHorizontal.toPx()
                    val insetY = paddingVertical.toPx()
                    val layout = textLayout ?: return@drawBehind
                    val lines = (0 until layout.lineCount).mapNotNull { index ->
                        // An empty line in a multi-line cue has no words to cover.
                        val start = layout.getLineStart(index)
                        val end = layout.getLineEnd(index)
                        if (text.substring(start, end).isBlank()) return@mapNotNull null
                        SubtitleRect(
                            left = layout.getLineLeft(index) + insetX,
                            top = layout.getLineTop(index) + insetY,
                            right = layout.getLineRight(index) + insetX,
                            bottom = layout.getLineBottom(index) + insetY,
                        )
                    }
                    val radius = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                    subtitleBackgroundBoxes(
                        style = state.backgroundStyle,
                        lines = lines,
                        containerWidth = size.width,
                        containerHeight = size.height,
                        paddingHorizontal = insetX,
                        paddingVertical = insetY,
                    ).forEach { box ->
                        drawRoundRect(
                            color = Color(state.backgroundColor),
                            topLeft = Offset(box.left, box.top),
                            size = Size(box.width, box.height),
                            cornerRadius = radius,
                        )
                    }
                }
                .padding(horizontal = paddingHorizontal, vertical = paddingVertical)
        val cue: @Composable (Modifier, Color, TextStyle) -> Unit = { modifier, color, style ->
            Text(
                text = text,
                color = color,
                fontSize = state.fontSizeSp.sp,
                fontFamily = fontFamily,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                textAlign = textAlign,
                style = style,
                onTextLayout = { textLayout = it },
                modifier = modifier,
            )
        }
        val plainModifier = textModifier.padding(horizontal = paddingHorizontal, vertical = paddingVertical)
        val edgeColor = Color(state.borderColor)
        val size = state.borderSize
        // Transparent copy underneath: it only carries the background boxes.
        cue(backgroundModifier, Color.Transparent, TextStyle.Default)
        if (state.edgeStyle == SubtitleEdgeStyle.OUTLINE && size > 0f) {
            cue(plainModifier, edgeColor, TextStyle(drawStyle = Stroke(width = size, join = StrokeJoin.Round)))
        }
        // Offsets are a fraction of the size slider so the largest setting stays attached to the glyphs.
        val offset = size / 4f
        val shadow = if (size <= 0f) {
            null
        } else {
            when (state.edgeStyle) {
                SubtitleEdgeStyle.SOFT_SHADOW -> Shadow(color = edgeColor, blurRadius = size)
                SubtitleEdgeStyle.DROP_SHADOW -> Shadow(edgeColor, Offset(offset, offset), blurRadius = offset)
                SubtitleEdgeStyle.RAISED -> Shadow(edgeColor, Offset(offset, offset), blurRadius = 0.01f)
                SubtitleEdgeStyle.DEPRESSED -> Shadow(edgeColor, Offset(-offset, -offset), blurRadius = 0.01f)
                SubtitleEdgeStyle.OUTLINE -> null
            }
        }
        cue(plainModifier, Color(state.textColor), TextStyle(shadow = shadow))
    }
}

private fun SubtitleFontFamily.toComposeFontFamily(customFontPath: String?): FontFamily = when (this) {
    SubtitleFontFamily.CUSTOM -> customFontPath
        ?.let { runCatching { FontFamily(Typeface.Builder(it).build()!!) }.getOrNull() }
        ?: FontFamily.SansSerif
    SubtitleFontFamily.SANS -> FontFamily.SansSerif
    SubtitleFontFamily.SERIF -> FontFamily.Serif
    SubtitleFontFamily.MONOSPACE -> FontFamily.Monospace
}
