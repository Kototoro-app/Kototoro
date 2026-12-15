package org.skepsun.kototoro.core.ui.continuebar

import org.skepsun.kototoro.list.domain.ReadingProgress
import kotlin.math.abs
import kotlin.math.pow

/**
 * Pure eligibility, metadata formatting, threshold-triggered scroll intent reducer,
 * unpinned-hide offset math, and spring-overshoot-aware morph geometry solver for the
 * iOS Glass floating Continue Reading bar.
 *
 * Lives in `core-ui/commonMain` so presentation rules and geometry remain platform-neutral
 * and directly unit-testable on JVM while Android supplies `GlassSurface`, Coil artwork,
 * and navigation shell wiring.
 */

fun shouldUseIosFloatingContinueBar(
    isIosStyle: Boolean,
    isNavFloating: Boolean,
    isLayeredSurface: Boolean,
    isLandscapeNavigation: Boolean,
    isTvPresentation: Boolean,
    isResumeEnabled: Boolean,
    hasResumeContent: Boolean,
    isLandscapeOrientation: Boolean = false,
): Boolean = isIosStyle &&
    isNavFloating &&
    !isLayeredSurface &&
    !isLandscapeNavigation &&
    !isLandscapeOrientation &&
    !isTvPresentation &&
    isResumeEnabled &&
    hasResumeContent

/**
 * Formats reading progress using the canonical [ReadingProgress] boundary rules:
 * - invalid / null / `<= 0f` -> omitted (`null`)
 * - `0f < percent < 0.01f` -> [belowOnePercentLabel] (e.g. `<1%`)
 * - `0.99999f` and `1f` -> `100%`
 */
fun formatContinueReadingProgress(
    percent: Float?,
    belowOnePercentLabel: String,
): String? {
    if (percent == null || !ReadingProgress.isValid(percent) || percent <= 0f) {
        return null
    }
    val displayed = ReadingProgress.normalizeCompleted(percent)
    val wholePercent = ReadingProgress.percentToString(displayed)
    return if (wholePercent == "0") {
        belowOnePercentLabel
    } else {
        "$wholePercent%"
    }
}

data class ContinueReadingSubtitle(
    val leadingText: String,
    val trailingProgressText: String?,
    val fullText: String,
)

/**
 * Builds the secondary line shown in the expanded Continue Reading bar (e.g.
 * `Continue reading · Ch. 12 · 35%`), omitting chapter or progress gracefully when absent.
 * Keeping [trailingProgressText] separate allows the UI to ellipsize long chapter titles
 * without clipping the percentage.
 */
fun buildContinueReadingSubtitle(
    actionLabel: String,
    chapterLabel: String?,
    progressLabel: String?,
    separator: String = " · ",
): ContinueReadingSubtitle {
    val cleanAction = actionLabel.trim().takeIf { it.isNotEmpty() }
    val cleanChapter = chapterLabel?.trim()?.takeIf { it.isNotEmpty() }
    val cleanProgress = progressLabel?.trim()?.takeIf { it.isNotEmpty() }
    val leading = listOfNotNull(cleanAction, cleanChapter).joinToString(separator)
    val full = listOfNotNull(leading.takeIf { it.isNotEmpty() }, cleanProgress).joinToString(separator)
    return ContinueReadingSubtitle(
        leadingText = leading,
        trailingProgressText = cleanProgress,
        fullText = full,
    )
}

/**
 * Discrete threshold-triggered scroll state for the iOS Glass Continue Reading bar.
 *
 * The animation itself is never linearly scrubbed 1:1 to finger pixels; instead, scroll deltas
 * accumulate until an intentional threshold is crossed, at which point [isCollapsed] flips and
 * the controller plays a smooth, interruptible spring animation between `0f` and `1f`.
 *
 * @property isCollapsed `false` = expanded floating capsule above the bottom navigation,
 *   `true` = collapsed circular button beside the bottom navigation.
 * @property accumulatedDeltaPx continuous scroll travel in the current gesture direction since
 *   the last direction change or state transition (`< 0f` = down, `> 0f` = up).
 * @property estimatedScrollFromTopPx non-negative tracked scroll depth from the top of the
 *   current scrollable page, or `null` when the tab's restored scroll offset is unknown.
 */
data class ContinueBarScrollState(
    val isCollapsed: Boolean = false,
    val accumulatedDeltaPx: Float = 0f,
    val estimatedScrollFromTopPx: Float? = 0f,
)

/**
 * Feeds one consumed vertical scroll delta into the discrete threshold state machine.
 *
 * Compose nested-scroll sign convention:
 * - `deltaY < 0f` -> user scrolling down (content moving up) -> intent to collapse
 * - `deltaY > 0f` -> user scrolling up (content moving down) -> intent to expand
 *
 * Small accidental scrolls or direction jitter below [collapseThresholdPx] / [expandThresholdPx]
 * never toggle [ContinueBarScrollState.isCollapsed].
 */
fun advanceContinueBarScrollState(
    current: ContinueBarScrollState,
    deltaY: Float,
    collapseThresholdPx: Float,
    expandThresholdPx: Float,
    topExpandZonePx: Float,
    minUpwardScrollNearTopPx: Float,
): ContinueBarScrollState {
    if (!deltaY.isFinite() || deltaY == 0f) return current
    val safeCollapseThreshold = collapseThresholdPx.coerceAtLeast(1f)
    val safeExpandThreshold = expandThresholdPx.coerceAtLeast(1f)
    val safeTopZone = topExpandZonePx.coerceAtLeast(0f)
    val safeMinUpNearTop = minUpwardScrollNearTopPx.coerceAtLeast(0f)

    // Content moving up (`deltaY < 0`) increases distance from top; moving down decreases it.
    // Leave depth as `null` when restoring a tab whose initial scroll position is unknown.
    val nextScrollDepth = current.estimatedScrollFromTopPx?.let { depth ->
        (depth - deltaY).coerceAtLeast(0f)
    }

    if (!current.isCollapsed) {
        if (deltaY > 0f) {
            return ContinueBarScrollState(
                isCollapsed = false,
                accumulatedDeltaPx = 0f,
                estimatedScrollFromTopPx = nextScrollDepth,
            )
        }
        val nextAccum = current.accumulatedDeltaPx.coerceAtMost(0f) + deltaY
        val downDistance = -nextAccum
        return if (downDistance >= safeCollapseThreshold) {
            ContinueBarScrollState(
                isCollapsed = true,
                accumulatedDeltaPx = 0f,
                estimatedScrollFromTopPx = nextScrollDepth,
            )
        } else {
            ContinueBarScrollState(
                isCollapsed = false,
                accumulatedDeltaPx = nextAccum,
                estimatedScrollFromTopPx = nextScrollDepth,
            )
        }
    }

    // Currently collapsed (`isCollapsed == true`)
    if (deltaY < 0f) {
        return ContinueBarScrollState(
            isCollapsed = true,
            accumulatedDeltaPx = 0f,
            estimatedScrollFromTopPx = nextScrollDepth,
        )
    }
    val nextAccum = current.accumulatedDeltaPx.coerceAtLeast(0f) + deltaY
    val returnedNearTop = nextScrollDepth != null &&
        nextScrollDepth <= safeTopZone &&
        nextAccum >= safeMinUpNearTop
    return if (nextAccum >= safeExpandThreshold || returnedNearTop) {
        ContinueBarScrollState(
            isCollapsed = false,
            accumulatedDeltaPx = 0f,
            estimatedScrollFromTopPx = nextScrollDepth,
        )
    } else {
        ContinueBarScrollState(
            isCollapsed = true,
            accumulatedDeltaPx = nextAccum,
            estimatedScrollFromTopPx = nextScrollDepth,
        )
    }
}

/**
 * Handles unconsumed upward overscroll when the list is already at the very top (`available.y > 0f`),
 * confirming that scroll depth is `0f` and allowing a deliberate top pull to re-expand a
 * collapsed bar without triggering on a 1px brush.
 */
fun advanceContinueBarTopOverscroll(
    current: ContinueBarScrollState,
    availableUpDeltaY: Float,
    topOverscrollExpandThresholdPx: Float,
): ContinueBarScrollState {
    if (!availableUpDeltaY.isFinite() || availableUpDeltaY <= 0f) return current
    val safeThreshold = topOverscrollExpandThresholdPx.coerceAtLeast(1f)
    if (!current.isCollapsed) {
        return current.copy(accumulatedDeltaPx = 0f, estimatedScrollFromTopPx = 0f)
    }
    val nextAccum = current.accumulatedDeltaPx.coerceAtLeast(0f) + availableUpDeltaY
    return if (nextAccum >= safeThreshold) {
        ContinueBarScrollState(
            isCollapsed = false,
            accumulatedDeltaPx = 0f,
            estimatedScrollFromTopPx = 0f,
        )
    } else {
        ContinueBarScrollState(
            isCollapsed = true,
            accumulatedDeltaPx = nextAccum,
            estimatedScrollFromTopPx = 0f,
        )
    }
}

/**
 * Finalizes a gesture on fling/release. Commits a transition only if the user already scrolled
 * meaningfully in that direction AND imparted a decisive fling velocity; otherwise clears the
 * sub-threshold accumulator so tiny separate wobbles never add up into a false toggle.
 */
fun resolveContinueBarFlingState(
    current: ContinueBarScrollState,
    velocityY: Float,
    collapseFlingVelocityPxPerSec: Float,
    expandFlingVelocityPxPerSec: Float,
    collapseFlingMinDistancePx: Float,
    expandFlingMinDistancePx: Float,
): ContinueBarScrollState {
    if (!velocityY.isFinite()) {
        return current.copy(accumulatedDeltaPx = 0f)
    }
    val downDistance = (-current.accumulatedDeltaPx).coerceAtLeast(0f)
    val upDistance = current.accumulatedDeltaPx.coerceAtLeast(0f)
    val nextCollapsed = when {
        !current.isCollapsed &&
            downDistance >= collapseFlingMinDistancePx &&
            velocityY <= -abs(collapseFlingVelocityPxPerSec) -> true

        current.isCollapsed &&
            upDistance >= expandFlingMinDistancePx &&
            velocityY >= abs(expandFlingVelocityPxPerSec) -> false

        else -> current.isCollapsed
    }
    return current.copy(
        isCollapsed = nextCollapsed,
        accumulatedDeltaPx = 0f,
    )
}

/**
 * Computes the extra downward translation needed when an unpinned bottom navigation bar hides
 * while the Continue Reading bar is still expanded (for example after repeated small downward
 * drags below the collapse threshold). Returns `0f` when pinned/revealed or already collapsed,
 * and translates the full expanded height + gap off-screen when [bottomNavOffsetPx] reaches
 * [bottomNavHeightPx].
 */
fun resolveContinueBarHideExtraOffsetPx(
    bottomNavOffsetPx: Float,
    bottomNavHeightPx: Float,
    collapseProgress: Float,
    expandedBarHeightPx: Float,
    barNavGapPx: Float,
): Float {
    if (
        !bottomNavOffsetPx.isFinite() ||
        !bottomNavHeightPx.isFinite() ||
        bottomNavOffsetPx <= 0f ||
        bottomNavHeightPx <= 0f
    ) {
        return 0f
    }
    val hideFraction = (bottomNavOffsetPx / bottomNavHeightPx).coerceIn(0f, 1f)
    val expandedFraction = 1f - collapseProgress.coerceIn(0f, 1f)
    val extraStackHeight = (expandedBarHeightPx + barNavGapPx).coerceAtLeast(0f)
    return hideFraction * expandedFraction * extraStackHeight
}

/**
 * Computes the vertical clearance for transient bottom overlays (such as Favourites' source
 * health banner) so their action buttons stay unobstructed above the expanded Continue Reading bar
 * without altering list `contentPadding`.
 */
fun resolveContinueBarOverlayClearancePx(
    collapseProgress: Float,
    expandedBarHeightPx: Float,
    barNavGapPx: Float,
    bottomNavOffsetPx: Float = 0f,
    bottomNavHeightPx: Float = 0f,
): Float {
    val expandedFraction = 1f - collapseProgress.coerceIn(0f, 1f)
    val hideFraction = if (bottomNavHeightPx > 0f && bottomNavOffsetPx.isFinite()) {
        (bottomNavOffsetPx / bottomNavHeightPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    val visibleExpandedFraction = (expandedFraction * (1f - hideFraction)).coerceIn(0f, 1f)
    return visibleExpandedFraction * (expandedBarHeightPx + barNavGapPx).coerceAtLeast(0f)
}

/**
 * Synchronized outer layout geometry for the floating bottom navigation bar and the
 * morphing Continue Reading capsule in container-local coordinates (start-relative X so
 * `placeRelative` mirrors automatically in RTL).
 */
data class ContinueBarOuterGeometry(
    val navX: Float,
    val navY: Float,
    val navWidth: Float,
    val barX: Float,
    val barY: Float,
    val barWidth: Float,
    val barHeight: Float,
    val expandedBarWidth: Float,
    val totalHeight: Float,
)

/**
 * Resolves unified dock geometry for both the bottom navigation bar and the morphing
 * Continue Reading capsule across the entire supported floating nav height range (48–84 dp,
 * yielding 52–88 dp circular buttons) and shadow padding transitions (including 0 dp).
 *
 * Spring overshoot (`collapseProgress < 0f` or `> 1f`) is bounded separately from the
 * `[0f, 1f]` endpoint interpolation so both resting endpoints are preserved exactly regardless
 * of whether [fabSize] is smaller than, equal to, or larger than [expandedBarHeight].
 */
fun resolveContinueBarOuterGeometry(
    collapseProgress: Float,
    containerWidth: Float,
    outerHorizontalPadding: Float,
    topShadowPadding: Float,
    bottomShadowPadding: Float,
    barNavGap: Float,
    fabGap: Float,
    navHeight: Float,
    measuredWrapNavWidth: Float,
    expandedBarHeight: Float,
    minExpandedBarWidth: Float,
    maxExpandedBarWidth: Float,
    fabSize: Float,
    useFullWidthNav: Boolean,
): ContinueBarOuterGeometry {
    val safeContainerWidth = containerWidth.coerceAtLeast(0f)
    val safeOuterPad = outerHorizontalPadding.coerceAtLeast(0f)
    val safeTopShadow = topShadowPadding.coerceAtLeast(0f)
    val safeBottomShadow = bottomShadowPadding.coerceAtLeast(0f)
    val safeBarNavGap = barNavGap.coerceAtLeast(0f)
    val safeFabGap = fabGap.coerceAtLeast(0f)
    val safeFabSize = fabSize.coerceAtLeast(1f)
    val safeNavHeight = navHeight.coerceAtLeast(safeFabSize)
    val safeExpandedBarHeight = expandedBarHeight.coerceAtLeast(1f)

    val maxUsableWidth = (safeContainerWidth - safeOuterPad * 2f).coerceAtLeast(safeFabSize)
    val clampedMaxBarWidth = maxExpandedBarWidth.coerceAtMost(maxUsableWidth).coerceAtLeast(safeFabSize)
    val clampedMinBarWidth = minExpandedBarWidth.coerceAtMost(clampedMaxBarWidth)

    val rawP = if (collapseProgress.isFinite()) collapseProgress.coerceIn(-0.15f, 1.15f) else 0f
    val p = rawP.coerceIn(0f, 1f)
    val overshoot = rawP - p // < 0f on expand bounce, > 0f on collapse bounce

    // Single fluid diagonal arc: width gently leads vertical descent so the capsule
    // narrows gracefully as it swoops into the right-hand pocket beside the retracting nav bar.
    val widthFraction = 1f - (1f - p).pow(1.30f)
    val navContractFraction = smoothStep(0f, 0.94f, p)
    val yFraction = p.pow(1.18f)

    val navY = safeTopShadow + safeExpandedBarHeight + safeBarNavGap
    val totalHeight = navY + safeNavHeight + safeBottomShadow

    val dockWidth: Float
    val dockLeft: Float
    val collapsedNavWidth: Float

    if (useFullWidthNav) {
        dockWidth = maxUsableWidth
        dockLeft = safeOuterPad
        collapsedNavWidth = (dockWidth - safeFabGap - safeFabSize).coerceAtLeast(0f)
    } else {
        val targetDockWidth = if (measuredWrapNavWidth > 0f) {
            (measuredWrapNavWidth + safeFabGap + safeFabSize).coerceIn(clampedMinBarWidth, clampedMaxBarWidth)
        } else {
            clampedMaxBarWidth
        }
        dockWidth = targetDockWidth.coerceAtMost(maxUsableWidth)
        dockLeft = ((safeContainerWidth - dockWidth) / 2f).coerceAtLeast(safeOuterPad)
        collapsedNavWidth = (dockWidth - safeFabGap - safeFabSize).coerceAtLeast(0f)
    }

    val dockRight = dockLeft + dockWidth
    val fabCollapsedLeft = dockRight - safeFabSize

    // Base nav width interpolates smoothly from full dockWidth (expanded) to collapsedNavWidth.
    // Overshoot is bounded separately so exact resting endpoints are preserved.
    val baseNavWidth = lerpFloat(dockWidth, collapsedNavWidth, navContractFraction)
    val maxNavExpandBloom = (safeContainerWidth - dockLeft - safeOuterPad * 0.5f - dockWidth).coerceAtLeast(0f)
    val maxNavCollapseRetract = (collapsedNavWidth * 0.08f).coerceAtMost(safeFabSize * 0.10f).coerceAtLeast(0f)
    val navOvershootDelta = when {
        overshoot < 0f -> (-overshoot * safeFabSize * 0.70f).coerceIn(0f, maxNavExpandBloom)
        overshoot > 0f -> -(overshoot * safeFabSize * 0.70f).coerceIn(0f, maxNavCollapseRetract)
        else -> 0f
    }
    val navWidth = (baseNavWidth + navOvershootDelta).coerceAtLeast(0f)
    val navX = dockLeft

    // Continue bar width & horizontal position:
    // Overshoot is applied strictly as a bounded delta around baseBarWidth so exact endpoints hold.
    val baseBarWidth = lerpFloat(dockWidth, safeFabSize, widthFraction)
    val maxBarWidthBloom = (safeContainerWidth - safeOuterPad - dockWidth).coerceAtLeast(0f)
    val maxBarWidthSquish = (safeFabSize * 0.12f).coerceAtLeast(0f)
    val barWidthOvershoot = when {
        overshoot < 0f -> (-overshoot * minOf(safeExpandedBarHeight, safeFabSize) * 1.45f)
            .coerceIn(0f, maxBarWidthBloom)
        overshoot > 0f -> -(overshoot * safeFabSize * 1.45f).coerceIn(0f, maxBarWidthSquish)
        else -> 0f
    }
    val barWidth = (baseBarWidth + barWidthOvershoot).coerceAtLeast(1f)

    val barX = when {
        overshoot < 0f -> {
            val center = dockLeft + dockWidth / 2f
            (center - barWidth / 2f).coerceIn(0f, (safeContainerWidth - barWidth).coerceAtLeast(0f))
        }
        overshoot > 0f -> {
            val fabCenter = fabCollapsedLeft + safeFabSize / 2f
            (fabCenter - barWidth / 2f).coerceIn(0f, (safeContainerWidth - barWidth).coerceAtLeast(0f))
        }
        else -> {
            (dockRight - barWidth).coerceIn(0f, (safeContainerWidth - barWidth).coerceAtLeast(0f))
        }
    }

    // Height & Y: bound overshoot independently of baseBarHeight so every supported nav height
    // (including 64–84 dp where fabSize > expandedBarHeight) preserves exact endpoints with no crash.
    val baseBarHeight = lerpFloat(safeExpandedBarHeight, safeFabSize, yFraction)
    val maxBarHeightBloom = (safeTopShadow * 0.45f).coerceAtLeast(0f)
    val maxBarHeightSquish = (safeFabSize * 0.12f).coerceAtLeast(0f)
    val barHeightOvershoot = when {
        overshoot < 0f -> (-overshoot * minOf(safeExpandedBarHeight, safeFabSize) * 0.85f)
            .coerceIn(0f, maxBarHeightBloom)
        overshoot > 0f -> -(overshoot * safeFabSize * 0.85f).coerceIn(0f, maxBarHeightSquish)
        else -> 0f
    }
    val barHeight = (baseBarHeight + barHeightOvershoot).coerceAtLeast(1f)

    val barExpandedY = safeTopShadow
    val barCollapsedY = navY + (safeNavHeight - safeFabSize) / 2f
    val verticalTravel = (barCollapsedY - barExpandedY).coerceAtLeast(0f)
    val baseBarY = lerpFloat(barExpandedY, barCollapsedY, yFraction)
    val barYOvershoot = when {
        overshoot < 0f -> -((-overshoot * verticalTravel * 0.90f).coerceIn(0f, safeTopShadow * 0.75f))
        overshoot > 0f -> (overshoot * verticalTravel * 0.90f).coerceIn(0f, safeBottomShadow * 0.75f)
        else -> 0f
    }
    val heightCenterAdjustment = if (overshoot > 0f) (safeFabSize - barHeight) / 2f else 0f
    val maxValidBarY = (totalHeight - barHeight).coerceAtLeast(0f)
    val barY = (baseBarY + barYOvershoot + heightCenterAdjustment).coerceIn(0f, maxValidBarY)

    return ContinueBarOuterGeometry(
        navX = navX,
        navY = navY,
        navWidth = navWidth,
        barX = barX,
        barY = barY,
        barWidth = barWidth,
        barHeight = barHeight,
        expandedBarWidth = dockWidth,
        totalHeight = totalHeight,
    )
}

/** Shared Draw/Layout curve helpers so UI drawing and JVM policy tests never drift. */
fun resolveContinueBarCoverWashAlpha(collapseProgress: Float): Float =
    1f - smoothStep(0f, 0.45f, collapseProgress.coerceIn(0f, 1f))

fun resolveContinueBarCoverScrimAlpha(collapseProgress: Float, hasCover: Boolean): Float =
    if (hasCover) lerpFloat(0f, 0.42f, smoothStep(0.10f, 0.60f, collapseProgress.coerceIn(0f, 1f))) else 0f

fun resolveContinueBarPlaceholderAlpha(collapseProgress: Float, hasCover: Boolean): Float =
    if (!hasCover) 1f - smoothStep(0f, 0.40f, collapseProgress.coerceIn(0f, 1f)) else 0f

fun resolveContinueBarTextAlpha(collapseProgress: Float): Float {
    val rawTextFade = (1f - (collapseProgress.coerceIn(0f, 1f) / 0.32f)).coerceIn(0f, 1f)
    return rawTextFade * rawTextFade * (3f - 2f * rawTextFade)
}

fun resolveContinueBarTextTranslationX(collapseProgress: Float, textShiftMaxPx: Float): Float =
    textShiftMaxPx * (collapseProgress.coerceIn(0f, 1f) / 0.36f).coerceIn(0f, 1f)

fun resolveContinueBarIconColorFraction(collapseProgress: Float): Float =
    smoothStep(0.12f, 0.62f, collapseProgress.coerceIn(0f, 1f))

/**
 * Synchronized internal element geometry inside the single morphing Continue Reading capsule.
 * Every field is a continuous function of [collapseProgress] so all sub-elements transform
 * smoothly in Layout/Draw phases with zero recomposition.
 */
data class ContinueBarContentTransform(
    val coverX: Float,
    val coverY: Float,
    val coverWidth: Float,
    val coverHeight: Float,
    val coverCornerRadius: Float,
    val coverScrimAlpha: Float,
    val placeholderAlpha: Float,
    val coverWashAlpha: Float,
    val textAlpha: Float,
    val textTranslationX: Float,
    val iconX: Float,
    val iconY: Float,
    val iconColorFraction: Float,
)

fun resolveContinueBarContentTransform(
    collapseProgress: Float,
    barWidth: Float,
    barHeight: Float,
    expandedCoverWidth: Float,
    expandedCoverHeight: Float,
    expandedCoverStartPadding: Float,
    expandedCoverCornerRadius: Float,
    expandedIconEndPadding: Float,
    iconSize: Float,
    textShiftMaxPx: Float,
    hasCover: Boolean,
): ContinueBarContentTransform {
    val p = collapseProgress.coerceIn(0f, 1f)
    val coverProgress = smoothStep(0.10f, 0.64f, p)
    val iconPosProgress = smoothStep(0.14f, 0.80f, p)

    val coverWidth = lerpFloat(expandedCoverWidth, barWidth, coverProgress).coerceAtLeast(0f)
    val coverHeight = lerpFloat(expandedCoverHeight, barHeight, coverProgress).coerceAtLeast(0f)
    val expandedCoverY = ((barHeight - expandedCoverHeight) / 2f).coerceAtLeast(0f)
    val coverX = lerpFloat(expandedCoverStartPadding, 0f, coverProgress)
    val coverY = lerpFloat(expandedCoverY, 0f, coverProgress)
    val coverCornerRadius = lerpFloat(expandedCoverCornerRadius, barHeight / 2f, coverProgress).coerceAtLeast(0f)

    val expandedIconX = (barWidth - expandedIconEndPadding - iconSize).coerceAtLeast(0f)
    val collapsedIconX = ((barWidth - iconSize) / 2f).coerceAtLeast(0f)
    val iconX = lerpFloat(expandedIconX, collapsedIconX, iconPosProgress)
    val iconY = ((barHeight - iconSize) / 2f).coerceAtLeast(0f)

    return ContinueBarContentTransform(
        coverX = coverX,
        coverY = coverY,
        coverWidth = coverWidth,
        coverHeight = coverHeight,
        coverCornerRadius = coverCornerRadius,
        coverScrimAlpha = resolveContinueBarCoverScrimAlpha(p, hasCover),
        placeholderAlpha = resolveContinueBarPlaceholderAlpha(p, hasCover),
        coverWashAlpha = resolveContinueBarCoverWashAlpha(p),
        textAlpha = resolveContinueBarTextAlpha(p),
        textTranslationX = resolveContinueBarTextTranslationX(p, textShiftMaxPx),
        iconX = iconX,
        iconY = iconY,
        iconColorFraction = resolveContinueBarIconColorFraction(p),
    )
}

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction.coerceIn(0f, 1f)

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
