package org.skepsun.kototoro.main.ui.compose

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect

/**
 * Coordinates (in px, relative to the search overlay container) of a top-bar search trigger or
 * expanded search pill.
 */
@Immutable
data class SearchBarMorphRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height

    companion object {
        fun fromRootBounds(
            anchorInRoot: Rect?,
            rootBounds: Rect?,
        ): SearchBarMorphRect? {
            if (anchorInRoot == null || anchorInRoot.width <= 1f || anchorInRoot.height <= 1f) {
                return null
            }
            val originLeft = rootBounds?.left ?: 0f
            val originTop = rootBounds?.top ?: 0f
            return SearchBarMorphRect(
                left = anchorInRoot.left - originLeft,
                top = anchorInRoot.top - originTop,
                width = anchorInRoot.width,
                height = anchorInRoot.height,
            )
        }
    }
}

/**
 * Interpolates a search pill smoothly from its tapped top-bar [anchor] into its expanded [target]
 * geometry. Preserves subtle spring overshoot (`progress` slightly above `1f`) so the iOS Liquid
 * Glass morph settles with natural bounce instead of hitting a hard clamp. Falls back cleanly to
 * [target] when opened without an anchor (e.g. from Home recent searches).
 */
internal fun interpolateSearchBarRect(
    anchor: SearchBarMorphRect?,
    target: SearchBarMorphRect,
    progress: Float,
): SearchBarMorphRect {
    val t = progress.coerceIn(-0.04f, 1.06f)
    if (anchor == null) return target
    return SearchBarMorphRect(
        left = anchor.left + (target.left - anchor.left) * t,
        top = anchor.top + (target.top - anchor.top) * t,
        width = (anchor.width + (target.width - anchor.width) * t).coerceAtLeast(1f),
        height = (anchor.height + (target.height - anchor.height) * t).coerceAtLeast(1f),
    )
}

/**
 * Alpha multiplier applied to the surrounding top-bar controls (title, segmented switcher, action
 * buttons) while the search pill expands across the top bar. Fades out quickly during the first
 * half of the morph so adjacent controls never collide with the extending pill.
 */
internal fun computeTopChromeSearchFade(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return (1f - p * 2.2f).coerceIn(0f, 1f)
}

/**
 * Alpha for the search field input text/placeholder inside a morphing capsule. When starting from
 * a compact circular search icon (e.g. Explore), holds text faded until the capsule has widened
 * enough to prevent clipping; when starting from a wide pill, keeps text visible immediately.
 */
internal fun computeMorphingFieldTextAlpha(
    progress: Float,
    startsCompactCircle: Boolean,
): Float {
    val p = progress.coerceIn(0f, 1f)
    return if (startsCompactCircle) {
        ((p - 0.18f) / 0.44f).coerceIn(0f, 1f)
    } else {
        1f
    }
}

/**
 * Alpha for the resting top-bar placeholder (`"Search..."`) during a wide-pill morph so frame 0
 * and retract landing match [org.skepsun.kototoro.core.ui.topbar.TopBarSearchPillContent] with
 * zero text flash.
 */
internal fun computeRestingPlaceholderAlpha(
    progress: Float,
    startsCompactCircle: Boolean,
): Float {
    if (startsCompactCircle) return 0f
    val p = progress.coerceIn(0f, 1f)
    return (1f - p / 0.42f).coerceIn(0f, 1f)
}

/**
 * Alpha for the scope-specific active placeholder (`"Search AniList"`, `"Search content"`, etc.)
 * as it cross-fades in over the resting placeholder during the morph.
 */
internal fun computeActivePlaceholderAlpha(
    progress: Float,
    startsCompactCircle: Boolean,
): Float {
    if (startsCompactCircle) {
        return computeMorphingFieldTextAlpha(progress, startsCompactCircle = true)
    }
    val p = progress.coerceIn(0f, 1f)
    return ((p - 0.32f) / 0.48f).coerceIn(0f, 1f)
}

/** Alpha for the trailing circular Liquid Glass close button as it blooms beside the pill. */
internal fun computeCloseButtonAlpha(progress: Float): Float =
    ((progress.coerceIn(0f, 1f) - 0.12f) / 0.56f).coerceIn(0f, 1f)

/** Scale for the trailing circular Liquid Glass close button during the morph (preserves gentle spring bounce). */
internal fun computeCloseButtonScale(progress: Float): Float {
    val base = ((progress.coerceIn(0f, 1f) - 0.08f) / 0.65f).coerceIn(0f, 1f)
    val overshoot = (progress - 1f).coerceIn(0f, 0.08f) * 0.6f
    return 0.62f + 0.38f * base + overshoot
}
