package org.skepsun.kototoro.reader.core

/**
 * Geometric placement of a page inside a [PagedSlot] and in the overall [PagedReaderScene].
 */
data class PagedPagePlacement(
    val pageId: PageId,
    /** Bounds of the page relative to the slot's top-left origin (0, 0). */
    val boundsInSlot: FloatRect,
    /** Absolute bounds of the page in the scene space. */
    val sceneBounds: FloatRect,
)

/**
 * A discrete paging container holding one or more pages (single page or double-page spread).
 */
data class PagedSlot(
    val slotIndex: Int,
    /** Absolute bounds of this slot in the scene space. */
    val bounds: FloatRect,
    /** Placements of each constituent page within this slot. */
    val placements: List<PagedPagePlacement>,
    /**
     * The primary reading progress anchor [PageId] represented by this slot.
     * Guarantees deterministic progress persistence across screen rotations and double-page re-spreads.
     */
    val progressAnchorPageId: PageId,
) {
    val pageIds: List<PageId> get() = placements.map { it.pageId }

    fun containsPage(pageId: PageId): Boolean = placements.any { it.pageId == pageId }
    /** Inverse camera bounds may extend beyond the discrete slot when native content overflows. */
    fun contentViewport(scale: Float, offsetX: Float, offsetY: Float): FloatRect {
        val centerX = bounds.width / 2f
        val centerY = bounds.height / 2f
        return FloatRect.fromLtwh(
            bounds.left + centerX + (-offsetX - centerX) / scale,
            bounds.top + centerY + (-offsetY - centerY) / scale,
            bounds.width / scale,
            bounds.height / scale,
        )
    }

    fun visibleContentNodes(scale: Float, offsetX: Float, offsetY: Float): List<VisibleNode> {
        val viewport = contentViewport(scale, offsetX, offsetY)
        return placements.mapNotNull { placement ->
            val intersection = placement.sceneBounds.intersectionOrNull(viewport) ?: return@mapNotNull null
            if (intersection.width <= 0f || intersection.height <= 0f) return@mapNotNull null
            VisibleNode(placement.pageId, placement.sceneBounds, intersection)
        }
    }

    /**
     * Content of this slot that the screen actually shows, bounded by [screenViewportBounds].
     *
     * [visibleContentNodes] answers a different question: what this slot's own viewport shows. For a
     * neighbouring slot, which is rendered at its saved scale (often 1.0), that answer is the whole
     * page - and asking the image pipeline for the whole page as *visible* pins a page's worth of
     * level-zero tiles, hundreds of megabytes at high zoom. Intersecting with the screen viewport is
     * the only honest bound.
     */
    fun screenVisibleContentNodes(
        screenViewportBounds: FloatRect,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        isPinnedToViewport: Boolean = false,
        isRightToLeft: Boolean = false,
    ): List<VisibleNode> {
        // A transition may visually pin this slot to the viewport even though its untransformed
        // scene bounds only touch a narrow screen strip. In that case the slot viewport is the
        // honest visibility bound; clipping against the scene viewport would starve the tiled
        // renderer of most of the page that Cover currently exposes.
        if (isPinnedToViewport) return visibleContentNodes(scale, offsetX, offsetY)
        val overlap = bounds.intersectionOrNull(screenViewportBounds) ?: return emptyList()
        // RTL reverses the order of slots on screen while leaving page coordinates inside each slot intact.
        val left = if (isRightToLeft) bounds.right - overlap.right else overlap.left - bounds.left
        val top = overlap.top - bounds.top
        val camera = contentViewport(scale, offsetX, offsetY)
        val visibleBounds = FloatRect.fromLtwh(
            camera.left + left / scale,
            camera.top + top / scale,
            overlap.width / scale,
            overlap.height / scale,
        )
        return placements.mapNotNull { placement ->
            val clipped = placement.sceneBounds.intersectionOrNull(visibleBounds) ?: return@mapNotNull null
            VisibleNode(placement.pageId, placement.sceneBounds, clipped)
        }
    }

}
