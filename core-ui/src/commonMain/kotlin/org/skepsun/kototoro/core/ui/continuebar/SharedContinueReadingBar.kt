package org.skepsun.kototoro.core.ui.continuebar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Visual metrics for the expanded floating Continue Reading bar. */
object FloatingContinueBarMetrics {
    val MinExpandedHeight: Dp = 58.dp
    val BarNavGap: Dp = 8.dp
    val MinExpandedWidth: Dp = 280.dp
    val MaxExpandedWidth: Dp = 420.dp
    val CoverWidth: Dp = 28.dp
    val CoverHeight: Dp = 40.dp
    val CoverStartPadding: Dp = 13.dp
    val CoverCornerRadius: Dp = 6.dp
    val CoverTextGap: Dp = 11.dp
    val IconEndPadding: Dp = 17.dp
    val TextIconGap: Dp = 10.dp
    val IconSize: Dp = 23.dp
    val VerticalTextPadding: Dp = 14.dp
    val TitleSubtitleGap: Dp = 1.dp
}

/**
 * Resolves the expanded Continue Reading bar height by budgeting title and subtitle line heights
 * separately so Android 14+ non-linear font scaling (up to 2x) never clips stacked text lines.
 */
fun resolveExpandedContinueBarHeightDp(
    titleLineHeightDp: Dp,
    subtitleLineHeightDp: Dp,
): Dp = maxOf(
    FloatingContinueBarMetrics.MinExpandedHeight,
    titleLineHeightDp + subtitleLineHeightDp +
        FloatingContinueBarMetrics.TitleSubtitleGap +
        FloatingContinueBarMetrics.VerticalTextPadding,
)

private const val LayoutIdCover = "continue_bar_cover"
private const val LayoutIdText = "continue_bar_text"
private const val LayoutIdIcon = "continue_bar_icon"

/**
 * Reusable [Shape] whose corner radius is evaluated on demand in layout/draw without
 * allocating a new shape object on every animation frame.
 */
private class DynamicRoundedRectShape(
    private val cornerRadiusPxProvider: () -> Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radius = cornerRadiusPxProvider().coerceIn(0f, size.minDimension / 2f)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(radius, radius),
            ),
        )
    }
}

/**
 * Shared morphing interior of the floating Continue Reading bar.
 *
 * All scroll-driven reads of [collapseProgressProvider] are deferred strictly to the Layout
 * and Draw phases so scrolling between expanded capsule (`0f`) and circular FAB (`1f`) triggers
 * zero recompositions and keeps a single cover image, a single text block, and a single icon
 * node alive across the entire physical transformation.
 */
@Composable
fun SharedContinueReadingBarContent(
    title: String,
    subtitle: ContinueReadingSubtitle,
    hasCover: Boolean,
    collapseProgressProvider: () -> Float,
    expandedBarWidthPxProvider: () -> Int,
    actionIconPainter: Painter,
    expandedIconTint: Color,
    collapsedIconTint: Color,
    coverWashColor: Color?,
    isDarkTheme: Boolean,
    coverContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layoutDirection = LocalLayoutDirection.current
    val coverCornerRadiusPxHolder = remember { floatArrayOf(0f) }
    val dynamicCoverShape = remember(coverCornerRadiusPxHolder) {
        DynamicRoundedRectShape { coverCornerRadiusPxHolder[0] }
    }
    val placeholderTint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDarkTheme) 0.14f else 0.08f)

    Layout(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val tint = coverWashColor ?: return@drawBehind
                val washFactor = resolveContinueBarCoverWashAlpha(collapseProgressProvider())
                if (washFactor <= 0.001f) return@drawBehind
                val peakAlpha = (if (isDarkTheme) 0.14f else 0.09f) * washFactor
                val startX = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                val endX = if (layoutDirection == LayoutDirection.Rtl) size.width * 0.25f else size.width * 0.75f
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            tint.copy(alpha = peakAlpha),
                            tint.copy(alpha = peakAlpha * 0.35f),
                            Color.Transparent,
                        ),
                        startX = startX,
                        endX = endX,
                    ),
                )
            },
        content = {
            // Single cover container: transitions from a 28x40 portrait rounded thumbnail on the left
            // to the full circular FAB artwork with its 0.38f dark scrim in the collapsed state.
            Box(
                modifier = Modifier
                    .layoutId(LayoutIdCover)
                    .graphicsLayer {
                        shape = dynamicCoverShape
                        clip = true
                        if (!hasCover) {
                            alpha = resolveContinueBarPlaceholderAlpha(
                                collapseProgress = collapseProgressProvider(),
                                hasCover = false,
                            )
                        }
                    },
            ) {
                if (hasCover) {
                    coverContent(Modifier.fillMaxSize())
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val scrimAlpha = resolveContinueBarCoverScrimAlpha(
                                    collapseProgress = collapseProgressProvider(),
                                    hasCover = true,
                                )
                                if (scrimAlpha > 0.001f) {
                                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                                }
                            },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(placeholderTint),
                    )
                }
            }

            // Title + subtitle column: measured at full resting text width so text never squishes
            // or re-wraps during collapse; fades smoothly in Draw phase before capsule narrows.
            Column(
                modifier = Modifier
                    .layoutId(LayoutIdText)
                    .graphicsLayer {
                        val progress = collapseProgressProvider()
                        alpha = resolveContinueBarTextAlpha(progress)
                        val shiftPx = resolveContinueBarTextTranslationX(
                            collapseProgress = progress,
                            textShiftMaxPx = 10.dp.toPx(),
                        )
                        translationX = if (layoutDirection == LayoutDirection.Rtl) -shiftPx else shiftPx
                    },
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.fullText.isNotEmpty()) {
                    if (subtitle.trailingProgressText != null && subtitle.leadingText.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = subtitle.leadingText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = " · ${subtitle.trailingProgressText}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    } else {
                        Text(
                            text = subtitle.fullText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Single reading/play icon: glides smoothly from right-aligned in the expanded bar to
            // dead-center in the collapsed circular FAB, with Draw-phase tint interpolation.
            Box(
                modifier = Modifier
                    .layoutId(LayoutIdIcon)
                    .drawBehind {
                        val fraction = resolveContinueBarIconColorFraction(collapseProgressProvider())
                        val tint = lerp(expandedIconTint, collapsedIconTint, fraction)
                        with(actionIconPainter) {
                            draw(
                                size = size,
                                colorFilter = ColorFilter.tint(tint),
                            )
                        }
                    },
            )
        },
    ) { measurables, constraints ->
        val p = collapseProgressProvider().coerceIn(0f, 1f)
        val barWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val barHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val coverW = FloatingContinueBarMetrics.CoverWidth.toPx()
        val coverH = FloatingContinueBarMetrics.CoverHeight.toPx()
        val coverStart = FloatingContinueBarMetrics.CoverStartPadding.toPx()
        val coverRadius = FloatingContinueBarMetrics.CoverCornerRadius.toPx()
        val coverTextGap = FloatingContinueBarMetrics.CoverTextGap.toPx()
        val iconEnd = FloatingContinueBarMetrics.IconEndPadding.toPx()
        val textIconGap = FloatingContinueBarMetrics.TextIconGap.toPx()
        val iconSizePx = FloatingContinueBarMetrics.IconSize.toPx()

        val transform = resolveContinueBarContentTransform(
            collapseProgress = p,
            barWidth = barWidthPx,
            barHeight = barHeightPx,
            expandedCoverWidth = coverW,
            expandedCoverHeight = coverH,
            expandedCoverStartPadding = coverStart,
            expandedCoverCornerRadius = coverRadius,
            expandedIconEndPadding = iconEnd,
            iconSize = iconSizePx,
            textShiftMaxPx = 10.dp.toPx(),
            hasCover = hasCover,
        )
        coverCornerRadiusPxHolder[0] = transform.coverCornerRadius

        val coverMeasurable = measurables.first { it.layoutId == LayoutIdCover }
        val textMeasurable = measurables.first { it.layoutId == LayoutIdText }
        val iconMeasurable = measurables.first { it.layoutId == LayoutIdIcon }

        val coverPlaceable = coverMeasurable.measure(
            Constraints.fixed(
                width = transform.coverWidth.roundToInt().coerceAtLeast(0),
                height = transform.coverHeight.roundToInt().coerceAtLeast(0),
            ),
        )
        val textStartPx = coverStart + coverW + coverTextGap
        val textEndReservedPx = iconEnd + iconSizePx + textIconGap
        val referenceWidthPx = expandedBarWidthPxProvider().takeIf { it > 0 }?.toFloat() ?: barWidthPx
        val textMaxWidth = (referenceWidthPx - textStartPx - textEndReservedPx).roundToInt().coerceAtLeast(0)
        val textPlaceable = textMeasurable.measure(
            Constraints(
                minWidth = 0,
                maxWidth = textMaxWidth,
                minHeight = 0,
                maxHeight = constraints.maxHeight,
            ),
        )
        val iconSizeInt = iconSizePx.roundToInt().coerceAtLeast(1)
        val iconPlaceable = iconMeasurable.measure(
            Constraints.fixed(iconSizeInt, iconSizeInt),
        )

        layout(constraints.maxWidth, constraints.maxHeight) {
            coverPlaceable.placeRelative(
                x = transform.coverX.roundToInt(),
                y = transform.coverY.roundToInt(),
            )
            if (transform.textAlpha > 0.001f && textPlaceable.width > 0) {
                textPlaceable.placeRelative(
                    x = textStartPx.roundToInt(),
                    y = ((constraints.maxHeight - textPlaceable.height) / 2f).roundToInt(),
                )
            }
            iconPlaceable.placeRelative(
                x = transform.iconX.roundToInt(),
                y = transform.iconY.roundToInt(),
            )
        }
    }
}
