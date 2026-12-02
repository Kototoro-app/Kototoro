package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle

/**
 * The Android poster's draw order, rim, spine and title scrim; hosts supply image and badge content.
 * [titleBottomInset] keeps the cover title clear of a bottom progress bar drawn by [progress].
 */
@Composable
fun TabletPosterCover(
    title: String,
    style: CompactPosterCardStyle,
    rimBorderBrush: Brush,
    cover: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
    compactOverlay: Boolean = true,
    titleBottomInset: Dp = 0.dp,
    overlays: @Composable BoxScope.() -> Unit = {},
    progress: @Composable BoxScope.() -> Unit = {},
) {
    val shape = RoundedCornerShape(style.cornerRadius)
    // Only the rim on top of the art: no drop shadow or book-spine gradient, so the badges and the
    // title scrim are the only layers drawn over a cover.
    Box(modifier.clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant).border(0.5.dp, rimBorderBrush, shape)) {
        cover()
        overlays()
        if (compactOverlay) CompactGridTitleOverlay(title, compactGridTitleOverlayHeight(style.posterHeight),
            compactPosterTitleFontSize(style), Modifier.align(Alignment.BottomCenter),
            bottomInset = titleBottomInset)
        progress()
    }
}

// The first line of a two-line title sits around the 40-60% stops; they carry enough black for it
// to stay legible over lettering printed on the cover itself.
private val CompactGridScrimStops = arrayOf(
    0.0f to Color.Transparent,
    0.20f to Color.Black.copy(alpha = 0.08f),
    0.40f to Color.Black.copy(alpha = 0.26f),
    0.60f to Color.Black.copy(alpha = 0.46f),
    0.80f to Color.Black.copy(alpha = 0.62f),
    1.0f to Color.Black.copy(alpha = 0.74f),
)

/** The title scrim at the bottom of a cover; [bottomInset] adds room below the title for a progress bar. */
@Composable
fun CompactGridTitleOverlay(
    title: String,
    height: Dp,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val overlayBrush = remember {
        Brush.verticalGradient(colorStops = CompactGridScrimStops)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(overlayBrush)
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp + bottomInset),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            modifier = Modifier.fillMaxWidth(),
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = fontSize,
                lineHeight = (fontSize.value + 3.5f).sp,
                fontWeight = FontWeight.SemiBold,
                // Narrow rail covers cannot hold a long word on one line; hyphenate it
                // instead of breaking it at an arbitrary letter ("Tide / r").
                hyphens = androidx.compose.ui.text.style.Hyphens.Auto,
                lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.75f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 5f,
                ),
            ),
            color = Color.White,
            softWrap = true,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The title under a cover, sized from the card actually drawn rather than the grid-size setting:
 * grids stretch their cells to fill a row, so the same setting can give very different widths.
 * About 13sp in a three-column phone grid; the height term keeps wide, short movie cards from
 * getting a title as large as their poster.
 */
fun posterTitleFontSize(style: CompactPosterCardStyle): TextUnit =
    minOf(style.itemWidth.value / 9f, style.posterHeight.value / 6.5f).coerceIn(12f, 16f).sp

/** The title on the cover: 1sp under [posterTitleFontSize], as white SemiBold over the scrim reads larger. */
fun compactPosterTitleFontSize(style: CompactPosterCardStyle): TextUnit =
    (posterTitleFontSize(style).value - 1f).sp

/** Scrim height of the compact grid title: room for two title lines on any cover size. */
fun compactGridTitleOverlayHeight(posterHeight: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp =
    (posterHeight.value * 0.42f).dp.coerceIn(54.dp, 72.dp)
