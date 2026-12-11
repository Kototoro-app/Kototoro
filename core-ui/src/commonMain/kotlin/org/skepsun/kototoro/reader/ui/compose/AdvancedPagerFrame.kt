package org.skepsun.kototoro.reader.ui.compose

import kotlin.math.abs

private const val COVER_PAGE_EPSILON = 0.001f

fun resolveAdvancedNavigationProgress(
    anchorPage: Int,
    currentPage: Int,
    currentPageOffsetFraction: Float,
): Float = ((currentPage - anchorPage) + currentPageOffsetFraction).coerceIn(-1f, 1f)

fun resolveAdvancedAnimationAnchor(
    anchorPage: Int,
    currentPage: Int,
    currentPageOffsetFraction: Float,
    isScrollInProgress: Boolean,
): Int {
    if (currentPage == anchorPage) return anchorPage
    if (abs(currentPageOffsetFraction) < COVER_PAGE_EPSILON) return currentPage
    if (!isScrollInProgress) return anchorPage

    val unboundedProgress = (currentPage - anchorPage) + currentPageOffsetFraction
    return if (abs(unboundedProgress) > 1f + COVER_PAGE_EPSILON) {
        // A new navigation started before the previous Pager animation became
        // idle. Commit the completed adjacent page as the next animation anchor.
        currentPage
    } else {
        anchorPage
    }
}

/**
 * The cover animates the earlier slot above the later one in both directions. Keep this
 * independent of scroll progress so a canceled turn cannot swap the layers as it settles.
 */
fun advancedPagerZIndex(page: Int): Float = -page.toFloat()

/**
 * Cancel the native pager placement for the page underneath the moving one. Read the pager's
 * live offset in the graphics layer, not in composition: placement can change without waiting
 * for recomposition, notably in the last frames of a canceled drag.
 */
fun advancedPagerPinOffset(
    page: Int,
    anchorPage: Int,
    currentPage: Int,
    currentPageOffsetFraction: Float,
    isScrollInProgress: Boolean,
    isReversed: Boolean,
): Float {
    val anchor = resolveAdvancedAnimationAnchor(
        anchorPage = anchorPage,
        currentPage = currentPage,
        currentPageOffsetFraction = currentPageOffsetFraction,
        isScrollInProgress = isScrollInProgress,
    )
    val travel = (currentPage - anchor) + currentPageOffsetFraction
    val pinnedPage = when {
        travel > 0f -> anchor + 1
        travel < 0f -> anchor
        else -> return 0f
    }
    if (page != pinnedPage) return 0f
    val nativeOffset = (currentPage - page) + currentPageOffsetFraction
    return if (isReversed) -nativeOffset else nativeOffset
}
