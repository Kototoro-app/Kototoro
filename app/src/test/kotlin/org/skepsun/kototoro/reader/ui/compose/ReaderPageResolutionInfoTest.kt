package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.reader.core.PageId
import org.skepsun.kototoro.reader.core.ZoomMode

class ReaderPageResolutionInfoTest {

    @Test
    fun `matches Komelia portrait fit resolution and percentage`() {
        val info = ReaderPageResolutionInfo(
            pageKey = 1L,
            originalWidthPx = 1725,
            originalHeightPx = 2475,
            displayedWidthPx = 1080,
            displayedHeightPx = 1550,
        )
        assertTrue(info.hasOriginalDimensions)
        assertTrue(info.hasDisplayedDimensions)
        assertFalse(info.hasDistinctRegion)
        assertEquals(63, resolveDisplayedScalePercent(info))
        assertEquals("1725 × 2475 px", formatPixelDimensions(1725, 2475))
    }

    @Test
    fun `reports 100 percent at 1 to 1 and over 100 percent when zoomed`() {
        val oneToOne = ReaderPageResolutionInfo(
            pageKey = 1L,
            originalWidthPx = 1725,
            originalHeightPx = 2475,
            displayedWidthPx = 1725,
            displayedHeightPx = 2475,
        )
        assertEquals(100, resolveDisplayedScalePercent(oneToOne))

        val zoomed = oneToOne.copy(displayedWidthPx = 2160, displayedHeightPx = 3100)
        assertEquals(125, resolveDisplayedScalePercent(zoomed))
    }

    @Test
    fun `uses cropped or split region as denominator while preserving original size`() {
        val cropped = ReaderPageResolutionInfo(
            pageKey = 2L,
            originalWidthPx = 1725,
            originalHeightPx = 2475,
            regionWidthPx = 1365,
            regionHeightPx = 2115,
            displayedWidthPx = 1080,
            displayedHeightPx = 1673,
            isCropped = true,
        )
        assertTrue(cropped.hasDistinctRegion)
        assertEquals(79, resolveDisplayedScalePercent(cropped))

        val split = ReaderPageResolutionInfo(
            pageKey = 3L,
            originalWidthPx = 3200,
            originalHeightPx = 2200,
            regionWidthPx = 1600,
            regionHeightPx = 2200,
            displayedWidthPx = 1080,
            displayedHeightPx = 1485,
            isSplit = true,
        )
        assertTrue(split.hasDistinctRegion)
        assertEquals(68, resolveDisplayedScalePercent(split))
    }

    @Test
    fun `returns null scale when original dimensions are still pending`() {
        val pending = ReaderPageResolutionInfo(
            pageKey = 4L,
            originalWidthPx = null,
            originalHeightPx = null,
            displayedWidthPx = 1080,
            displayedHeightPx = 1550,
        )
        assertFalse(pending.hasOriginalDimensions)
        assertNull(resolveDisplayedScalePercent(pending))
    }

    @Test
    fun `computeProjectedPageSizePx handles fit center, fit width, fit height and zoom`() {
        val fit = computeProjectedPageSizePx(1080, 2520, 1725, 2475, ZoomMode.FIT_CENTER, 1f)
        assertEquals(1080, fit?.width)
        assertEquals(1550, fit?.height)

        val zoomed2x = computeProjectedPageSizePx(1080, 2520, 1725, 2475, ZoomMode.FIT_CENTER, 2f)
        assertEquals(2160, zoomed2x?.width)
        assertEquals(3099, zoomed2x?.height)

        val fitHeight = computeProjectedPageSizePx(1968, 2184, 1725, 2475, ZoomMode.FIT_HEIGHT, 1f)
        assertEquals(1522, fitHeight?.width)
        assertEquals(2184, fitHeight?.height)
    }

    @Test
    fun `navigate and settings auto-expand sheet while page stays compact`() {
        assertFalse(shouldAutoExpandForDestination(ReaderMenuDestination.PAGE))
        assertTrue(shouldAutoExpandForDestination(ReaderMenuDestination.NAVIGATE))
        assertTrue(shouldAutoExpandForDestination(ReaderMenuDestination.SETTINGS))
    }

    @Test
    fun `metrics store ignores reports while unobserved and emits once observed`() {
        val store = ReaderPageMetricsStore()
        assertFalse(store.isObserved.value)
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 10L,
                originalWidthPx = 1725,
                originalHeightPx = 2475,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                rendererName = "ScenePaged",
            ),
        )
        assertEquals(0L, store.revision.value)
        assertNull(store.resolve(10L)?.displayedWidthPx)

        store.acquireObserver()
        assertTrue(store.isObserved.value)
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 10L,
                originalWidthPx = 1725,
                originalHeightPx = 2475,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                rendererName = "ScenePaged",
            ),
        )
        assertTrue(store.revision.value > 0L)
        assertEquals(1080, store.resolve(10L)?.displayedWidthPx)

        store.releaseObserver()
        assertFalse(store.isObserved.value)
    }

    @Test
    fun `authoritative original cannot be overwritten by enhancement or reduced decode`() {
        val store = ReaderPageMetricsStore()
        store.acquireObserver()
        store.recordAuthoritativeOriginal(20L, IntSize(1725, 2475))

        // Simulate SR enhanced report or reduced Coil decode attempting to pass a different size
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 20L,
                originalWidthPx = 3450,
                originalHeightPx = 4950,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                decodedWidthPx = 3450,
                decodedHeightPx = 4950,
                rendererName = "TelephotoSubsampling",
            ),
        )
        val afterEnhanced = store.resolve(20L)!!
        assertEquals(1725, afterEnhanced.originalWidthPx)
        assertEquals(2475, afterEnhanced.originalHeightPx)
        assertEquals(1080, afterEnhanced.displayedWidthPx)
        assertEquals(63, resolveDisplayedScalePercent(afterEnhanced))

        // Even if a stale wrong Original was reported before authoritative arrived, authoritative wins on resolve
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 21L,
                originalWidthPx = 862,
                originalHeightPx = 1237,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                rendererName = "CoilZoomable",
            ),
        )
        val resolved = store.resolve(21L, authoritativeOriginalSize = IntSize(1725, 2475))!!
        assertEquals(1725, resolved.originalWidthPx)
        assertEquals(2475, resolved.originalHeightPx)
        assertEquals(63, resolveDisplayedScalePercent(resolved))
    }

    @Test
    fun `disabling crop or invalidating renderer clears stale region and displayed metrics`() {
        val store = ReaderPageMetricsStore()
        store.acquireObserver()
        store.recordAuthoritativeOriginal(30L, IntSize(1725, 2475))
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 30L,
                regionWidthPx = 1361,
                regionHeightPx = 2111,
                displayedWidthPx = 1080,
                displayedHeightPx = 1675,
                isCropped = true,
                rendererName = "TelephotoSubsampling",
            ),
        )
        assertEquals(1361, store.resolve(30L)?.regionWidthPx)

        // Turning crop OFF must clear stale regionWidthPx/regionHeightPx immediately
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 30L,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                isCropped = false,
                rendererName = "TelephotoSubsampling",
            ),
        )
        val uncropped = store.resolve(30L)!!
        assertNull(uncropped.regionWidthPx)
        assertNull(uncropped.regionHeightPx)
        assertFalse(uncropped.hasDistinctRegion)
        assertEquals(1080, uncropped.displayedWidthPx)

        // Switching renderer invalidates Displayed while retaining authoritative Original
        store.invalidateDisplayed()
        val afterSwitch = store.resolve(30L)!!
        assertEquals(1725, afterSwitch.originalWidthPx)
        assertEquals(2475, afterSwitch.originalHeightPx)
        assertNull(afterSwitch.displayedWidthPx)
        assertFalse(afterSwitch.hasDisplayedDimensions)

        // Clearing single-page geometry removes stale fallback metrics while keeping authoritative Original
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 30L,
                displayedWidthPx = 2160,
                displayedHeightPx = 3100,
                rendererName = "WebtoonCoil",
            ),
        )
        assertEquals(2160, store.resolve(30L)?.displayedWidthPx)
        store.clearPageGeometry(30L)
        val afterClear = store.resolve(30L)!!
        assertEquals(1725, afterClear.originalWidthPx)
        assertEquals(2475, afterClear.originalHeightPx)
        assertNull(afterClear.displayedWidthPx)
    }

    @Test
    fun `completed unsuccessful original lookup marks unavailable while keeping displayed dimensions visible`() {
        val store = ReaderPageMetricsStore()
        store.acquireObserver()
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 40L,
                displayedWidthPx = 1080,
                displayedHeightPx = 1550,
                rendererName = "ScenePaged",
            ),
        )
        // Before lookup completes, original is pending (not unavailable).
        val pending = store.resolve(40L)!!
        assertFalse(pending.hasOriginalDimensions)
        assertFalse(pending.isOriginalUnavailable)
        assertEquals(1080, pending.displayedWidthPx)
        assertEquals(1550, pending.displayedHeightPx)

        // Completed lookup with evicted/unreadable original transitions to Unavailable while Displayed stays live.
        store.markOriginalUnavailable(40L)
        val unavailable = store.resolve(40L)!!
        assertFalse(unavailable.hasOriginalDimensions)
        assertTrue(unavailable.isOriginalUnavailable)
        assertEquals(1080, unavailable.displayedWidthPx)
        assertEquals(1550, unavailable.displayedHeightPx)
        assertNull(resolveDisplayedScalePercent(unavailable))

        // Subsequent live Displayed updates (e.g. zoom) preserve Unavailable without reverting to Pending.
        store.report(
            ReaderPageResolutionInfo(
                pageKey = 40L,
                displayedWidthPx = 2160,
                displayedHeightPx = 3100,
                rendererName = "ScenePaged",
            ),
        )
        val zoomed = store.resolve(40L)!!
        assertTrue(zoomed.isOriginalUnavailable)
        assertEquals(2160, zoomed.displayedWidthPx)
        assertEquals(3100, zoomed.displayedHeightPx)

        // If authoritative original dimensions later arrive, Unavailable clears automatically.
        store.recordAuthoritativeOriginal(40L, IntSize(1725, 2475))
        val recovered = store.resolve(40L)!!
        assertFalse(recovered.isOriginalUnavailable)
        assertEquals(1725, recovered.originalWidthPx)
        assertEquals(2475, recovered.originalHeightPx)
        assertEquals(125, resolveDisplayedScalePercent(recovered))
    }

    @Test
    fun `continuous scene metrics target prefers center reported active page over top visible page`() {
        val page1 = PageId(101L)
        val page2 = PageId(102L)
        val nextChapterPage1 = PageId(201L)

        // When Webtoon shows page 1 at the top and page 2 under the center line, the controller's
        // active page is page 2 even though progress.activePageId/statusPageId points to page 1.
        assertEquals(
            page2,
            resolveContinuousSceneMetricsPageId(
                reportedActiveKey = page2.value,
                statusPageId = page1,
                frameActivePageId = page1,
                visiblePageIds = listOf(page1, page2),
            ),
        )

        // Immediately after a chapter switch before lastReportedPages catches up, fall back to the
        // new chapter's visible frame page rather than returning a stale page from the old chapter.
        assertEquals(
            nextChapterPage1,
            resolveContinuousSceneMetricsPageId(
                reportedActiveKey = page2.value,
                statusPageId = page2,
                frameActivePageId = nextChapterPage1,
                visiblePageIds = listOf(nextChapterPage1),
            ),
        )
    }
}
