package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The Android cover badge pill, reading-progress bar/ring and rim brush. Hosts decide which badges
 * a card shows and supply icons; the colours, sizes and draw rules live here for both platforms.
 */

@Immutable
data class ContentCardBadgeMetrics(
    val containerHorizontalPadding: Dp = 7.dp,
    val containerVerticalPadding: Dp = 4.dp,
    val itemSpacing: Dp = 4.dp,
    val iconSize: Dp = 14.dp,
    val textSize: TextUnit = 11.sp,
    val outerPadding: Dp = 7.dp,
    val badgeEdgePadding: Dp = 0.dp,
    val progressSize: Dp = 26.dp,
    val progressAnchorInset: Dp = 8.dp,
    val progressSpacing: Dp = 4.dp,
    val innerCornerRadius: Dp = 10.dp,
)

fun contentCardBadgeMetricsFor(coverWidth: Dp, coverHeight: Dp? = null): ContentCardBadgeMetrics {
    // Landscape covers can be wide but short; either dimension can limit the badge size.
    val widthScale = coverWidth.value / 112f
    val heightScale = coverHeight?.value?.div(136f) ?: widthScale
    val scale = minOf(widthScale, heightScale).coerceIn(0.66f, 1.15f)
    val isSmallCard = coverWidth < 80.dp
    val progressSize = if (isSmallCard) 24.dp else 26.dp
    return ContentCardBadgeMetrics(
        containerHorizontalPadding = 7.dp * scale,
        containerVerticalPadding = 4.dp * scale,
        itemSpacing = 4.dp * scale,
        iconSize = 14.dp * scale,
        textSize = 11.sp * scale,
        outerPadding = 7.dp * scale,
        badgeEdgePadding = 0.dp,
        progressSize = if (coverHeight == null) progressSize else progressSize * scale,
        progressAnchorInset = 8.dp * scale,
        progressSpacing = 4.dp * scale,
        innerCornerRadius = 10.dp * scale,
    )
}

/** iOS systemRed lightened so the label stays legible on the dark translucent plate. */
private val ContentCardNsfwLabelIos = Color(0xFFFF6961)

/** A pill holding only the unread counter or only the NSFW mark gets its own accent; anything else is neutral. */
enum class ContentCardBadgeTone { NEUTRAL, COUNTER, NSFW }

@Immutable
data class ContentCardBadgeColors(
    val container: Color,
    val content: Color,
    val border: Color?,
)

@Composable
fun contentCardBadgeColors(tone: ContentCardBadgeTone, isIosStyle: Boolean): ContentCardBadgeColors {
    val scheme = MaterialTheme.colorScheme
    return when (tone) {
        // The neutral plate with only the label in the warning colour: in a library of adult works
        // a filled red pill on every cover drowns out the unread counter, the one alert that matters.
        ContentCardBadgeTone.NSFW -> if (isIosStyle) {
            ContentCardBadgeColors(Color.Black.copy(alpha = 0.60f), ContentCardNsfwLabelIos, Color.White.copy(alpha = 0.18f))
        } else {
            ContentCardBadgeColors(scheme.surfaceContainerHigh.copy(alpha = 0.88f), scheme.error, null)
        }
        ContentCardBadgeTone.COUNTER -> if (isIosStyle) {
            ContentCardBadgeColors(Color(0xFFFF3B30).copy(alpha = 0.92f), Color.White, null)
        } else {
            ContentCardBadgeColors(scheme.primary.copy(alpha = 0.92f), scheme.onPrimary, null)
        }
        ContentCardBadgeTone.NEUTRAL -> if (isIosStyle) {
            ContentCardBadgeColors(Color.Black.copy(alpha = 0.60f), Color.White, Color.White.copy(alpha = 0.18f))
        } else {
            ContentCardBadgeColors(scheme.surfaceContainerHigh.copy(alpha = 0.88f), scheme.onSurface, null)
        }
    }
}

@Composable
fun ContentCardBadgePill(
    tone: ContentCardBadgeTone,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(ContentCardBadgeColors) -> Unit,
) {
    val colors = contentCardBadgeColors(tone, isIosStyle)
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            .background(colors.container, shape)
            .then(colors.border?.let { Modifier.border(0.5.dp, it, shape) } ?: Modifier)
            .padding(horizontal = metrics.containerHorizontalPadding, vertical = metrics.containerVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.itemSpacing),
    ) {
        content(colors)
    }
}

@Composable
fun ContentCardBadgeText(text: String, color: Color, metrics: ContentCardBadgeMetrics) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = metrics.textSize, lineHeight = metrics.textSize),
        fontWeight = FontWeight.Bold,
    )
}

/** The standalone NSFW pill, styled like an NSFW-only corner pill. */
@Composable
fun ContentCardNsfwBadge(
    label: String,
    isIosStyle: Boolean,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
    modifier: Modifier = Modifier,
) = ContentCardBadgePill(
    tone = ContentCardBadgeTone.NSFW,
    isIosStyle = isIosStyle,
    metrics = metrics,
    modifier = modifier,
) { colors ->
    ContentCardBadgeText(label, colors.content, metrics)
}

/**
 * A corner badge for the work's reading status (reading / re-reading / on hold / dropped /
 * finished). The host resolves the icon and the accessible name; the tint follows the other
 * accent badges.
 */
@Composable
fun ContentCardReadingStatusBadge(
    icon: Painter,
    contentDescription: String?,
    metrics: ContentCardBadgeMetrics = ContentCardBadgeMetrics(),
) {
    Icon(
        painter = icon,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(metrics.iconSize),
    )
}

/** Height of [ContentCardBottomProgressBar]; a title drawn on the cover keeps this much clear of it. */
val ContentCardBottomProgressBarHeight: Dp = 4.dp

/** The 4dp bar along the cover's bottom edge; green once the work is completed. */
@Composable
fun ContentCardBottomProgressBar(
    percent: Float,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    if (percent !in 0f..1f || percent <= 0f) return
    val strokeColor = if (completed) Color(0xFF34C759) else MaterialTheme.colorScheme.primary
    val displayPercent = percent.coerceIn(0.04f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ContentCardBottomProgressBarHeight)
            .background(Color.Black.copy(alpha = 0.45f)),
    ) {
        val fillShape = if (displayPercent < 0.98f) {
            RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)
        } else {
            RectangleShape
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(displayPercent)
                .fillMaxHeight()
                .background(strokeColor, fillShape),
        )
    }
}

/** The circular badge variant: an arc with the host-formatted label, or [completedIcon] once read through. */
@Composable
fun ContentCardReadingProgressRing(
    percent: Float,
    completed: Boolean,
    label: String,
    completedIcon: Painter,
    modifier: Modifier = Modifier,
) {
    val fraction = percent.coerceIn(0f, 1f)
    val strokeColor = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    val contentColor = if (completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        // The label is sized from the ring, not the font scale: small grids shrink the ring to
        // ~17dp and a fixed 9-10sp "99%" no longer fit inside it (#771).
        val diameter = minOf(maxWidth, maxHeight)
        val labelSize = with(LocalDensity.current) {
            (diameter * progressRingLabelFraction(label.length)).toSp()
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = size.minDimension * 0.075f
            val arcDiameter = size.minDimension - strokeWidth
            drawCircle(color = backgroundColor, radius = size.minDimension / 2f)
            if (fraction > 0f && !completed) drawArc(
                color = strokeColor,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
                size = Size(arcDiameter, arcDiameter),
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
        }
        if (completed) {
            Icon(painter = completedIcon, contentDescription = null, tint = contentColor,
                modifier = Modifier.fillMaxSize(0.55f))
        } else {
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = labelSize,
                    lineHeight = labelSize,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.sp,
                ),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Label height as a share of the ring diameter; at the default 26dp ring this is 10.4/9.4/7.8sp. */
private fun progressRingLabelFraction(length: Int): Float = when {
    length <= 2 -> 0.40f
    length == 3 -> 0.36f
    else -> 0.30f
}

/**
 * Top rim-light bevel border brush for cover cards: a crisp highlight on the top edge fading to a
 * delicate ambient tone at the bottom. Hosts with their own light/dark preference pass [isDark].
 */
@Composable
fun rememberCoverRimBorderBrush(isIosStyle: Boolean, isDark: Boolean = isSystemInDarkTheme()): Brush {
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    return remember(isIosStyle, isDark, outlineVariant) {
        val topColor = if (isIosStyle) {
            if (isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.14f)
        } else {
            if (isDark) Color.White.copy(alpha = 0.22f) else outlineVariant.copy(alpha = 0.45f)
        }
        val midColor = if (isIosStyle) {
            if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.07f)
        } else {
            if (isDark) Color.White.copy(alpha = 0.08f) else outlineVariant.copy(alpha = 0.22f)
        }
        val bottomColor = if (isDark) Color.White.copy(alpha = 0.04f) else if (isIosStyle) {
            Color.Black.copy(alpha = 0.04f)
        } else {
            outlineVariant.copy(alpha = 0.10f)
        }
        Brush.verticalGradient(0.0f to topColor, 0.4f to midColor, 1.0f to bottomColor)
    }
}
