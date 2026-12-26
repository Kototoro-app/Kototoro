package org.skepsun.kototoro.core.ui.continuebar

import kotlin.math.pow

/** Pixel rectangle in the preview overlay's own coordinates. X is absolute, not start-relative. */
data class ContinuePreviewRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val centerX: Float get() = left + width / 2f
    val bottom: Float get() = top + height
}

/** Space around the opened panel, in pixels: system bars and cutouts plus the panel's own margin. */
data class ContinuePreviewInsets(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * Width of the cover in dp: about a third of the card, as on a book store's page, and never so tall that Continue
 * has to be scrolled to in a short window.
 */
fun resolveContinuePreviewPosterWidth(panelWidth: Float, maxPanelHeight: Float): Float {
    val byWidth = (panelWidth * 0.32f).coerceIn(96f, 128f)
    val byHeight = maxPanelHeight * 0.45f * ContinuePreviewMetrics.PosterAspectRatio
    return minOf(byWidth, byHeight).coerceAtLeast(56f)
}

/**
 * Resting place of the opened panel: docked to the bottom and centred over the button it grew from as far as
 * [insets] allow. On a phone it fills the width; on a wide window it stays a card on the button's side.
 */
fun resolveContinuePreviewTarget(
    containerWidth: Float,
    containerHeight: Float,
    insets: ContinuePreviewInsets,
    maxPanelWidth: Float,
    contentHeight: Float,
    anchorCenterX: Float,
): ContinuePreviewRect {
    val width = resolveContinuePreviewWidth(containerWidth, insets, maxPanelWidth)
    val height = contentHeight.coerceIn(1f, resolveContinuePreviewMaxHeight(containerHeight, insets))
    val maxLeft = (containerWidth - insets.right - width).coerceAtLeast(insets.left)
    return ContinuePreviewRect(
        left = (anchorCenterX - width / 2f).coerceIn(insets.left, maxLeft),
        top = containerHeight - insets.bottom - height,
        width = width,
        height = height,
    )
}

fun resolveContinuePreviewWidth(
    containerWidth: Float,
    insets: ContinuePreviewInsets,
    maxPanelWidth: Float,
): Float = (containerWidth - insets.left - insets.right).coerceAtMost(maxPanelWidth).coerceAtLeast(1f)

fun resolveContinuePreviewMaxHeight(
    containerHeight: Float,
    insets: ContinuePreviewInsets,
): Float = (containerHeight - insets.top - insets.bottom).coerceAtLeast(1f)

/**
 * The glass between the button (`progress = 0`) and the opened panel (`progress = 1`).
 *
 * Width leads height so the button first becomes a wide bar and then rises. Only the top edge follows the spring's
 * overshoot; the sides and the bottom stay inside the screen margins. [dragOffset] moves the opened panel down with
 * the finger and fades out with [progress], so letting go flows straight into the closing motion.
 */
fun resolveContinuePreviewRect(
    anchor: ContinuePreviewRect,
    target: ContinuePreviewRect,
    progress: Float,
    dragOffset: Float = 0f,
): ContinuePreviewRect {
    val raw = if (progress.isFinite()) progress.coerceIn(0f, 1.08f) else 0f
    val clamped = raw.coerceAtMost(1f)
    val widthFraction = 1f - (1f - clamped).pow(1.5f)
    val width = lerp(anchor.width, target.width, widthFraction)
    val centerX = lerp(anchor.centerX, target.centerX, widthFraction)
    val bottom = lerp(anchor.bottom, target.bottom, clamped)
    val height = lerp(anchor.height, target.height, raw).coerceAtLeast(1f)
    return ContinuePreviewRect(
        left = centerX - width / 2f,
        top = bottom - height + dragOffset.coerceAtLeast(0f) * clamped,
        width = width,
        height = height,
    )
}

/** Corner radius for a glass [height] between the button's capsule and the panel's card. */
fun resolveContinuePreviewCornerRadius(
    height: Float,
    anchorHeight: Float,
    targetHeight: Float,
    targetRadius: Float,
): Float {
    val fraction = if (targetHeight - anchorHeight > 1f) {
        ((height - anchorHeight) / (targetHeight - anchorHeight)).coerceIn(0f, 1f)
    } else {
        1f
    }
    return lerp(anchorHeight / 2f, targetRadius, fraction).coerceIn(0f, (height / 2f).coerceAtLeast(0f))
}

/**
 * Where the button draws its cover, inside the button's own bounds and at the poster's aspect ratio, for any state
 * between the wide bar's thumbnail and the round button's full-bleed artwork.
 */
fun resolveContinuePreviewCoverSource(
    anchorWidth: Float,
    anchorHeight: Float,
    collapseProgress: Float,
    thumbnailWidth: Float,
    thumbnailHeight: Float,
    thumbnailStartPadding: Float,
    posterAspectRatio: Float,
    isRtl: Boolean,
): ContinuePreviewRect {
    val bar = resolveContinueBarContentTransform(
        collapseProgress = collapseProgress,
        barWidth = anchorWidth,
        barHeight = anchorHeight,
        expandedCoverWidth = thumbnailWidth,
        expandedCoverHeight = thumbnailHeight,
        expandedCoverStartPadding = thumbnailStartPadding,
        expandedCoverCornerRadius = 0f,
        expandedIconEndPadding = 0f,
        iconSize = 0f,
        textShiftMaxPx = 0f,
        hasCover = true,
    )
    // The button crops its cover to fill; keep the whole cover and let the glass do the cropping.
    val width = maxOf(bar.coverWidth, bar.coverHeight * posterAspectRatio)
    val height = width / posterAspectRatio
    val coverLeft = if (isRtl) anchorWidth - bar.coverX - bar.coverWidth else bar.coverX
    return ContinuePreviewRect(
        left = coverLeft + (bar.coverWidth - width) / 2f,
        top = bar.coverY + (bar.coverHeight - height) / 2f,
        width = width,
        height = height,
    )
}

/** Whether all of a cover at [whole] can be seen, going by the part of it that is [visible]. */
fun isContinuePreviewCoverWhole(whole: ContinuePreviewRect, visible: ContinuePreviewRect): Boolean =
    whole.width - visible.width <= 1f && whole.height - visible.height <= 1f

/** The cover travels a little ahead of the glass so it never looks dragged along by it. */
fun resolveContinuePreviewCoverFraction(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return 1f - (1f - p).pow(1.35f)
}

/** Opacity of the button's own title and icon while the glass leaves its resting shape. */
fun resolveContinuePreviewBarAlpha(progress: Float): Float = 1f - smoothStep(0f, 0.24f, progress)

/** Opacity of everything in the panel except the cover, which is always visible. */
fun resolveContinuePreviewBodyAlpha(progress: Float): Float = smoothStep(0.34f, 0.82f, progress)

/** Strength of the cover-coloured plate that keeps text readable over the page behind the glass. */
fun resolveContinuePreviewPlateAlpha(progress: Float): Float = smoothStep(0.04f, 0.62f, progress)

/** Opacity of the card and the dimming behind it while they give way to the page they open. */
fun resolveContinuePreviewDepartingAlpha(departure: Float): Float = 1f - smoothStep(0f, 1f, departure)

/** A pull closes the panel once it went far enough, or was fast enough and still going down. */
fun shouldDismissContinuePreview(
    dragOffset: Float,
    velocityY: Float,
    dismissDistance: Float,
    dismissVelocity: Float,
): Boolean = when {
    dragOffset <= 0f -> false
    velocityY <= -dismissVelocity -> false
    velocityY >= dismissVelocity -> true
    else -> dragOffset >= dismissDistance
}

private fun lerp(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
