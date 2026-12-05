package org.skepsun.kototoro.reader.ui.colorfilter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderInspectDecodePolicyTest {

    private val region = InspectSourceRegion(
        leftPx = 0,
        topPx = 0,
        rightPx = 400,
        bottomPx = 600,
        screenLeftPx = 0f,
        screenTopPx = 0f,
        screenWidthPx = 400f,
        screenHeightPx = 600f,
    )

    @Test
    fun `low magnification never triggers a full resolution region decode`() {
        // A 4000 px wide strip fitted into 400 px: native is 10x.
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 1f, nativeScale = 10f))
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 4f, nativeScale = 10f))
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 8.9f, nativeScale = 10f))
    }

    @Test
    fun `decode starts near native and continues beyond it`() {
        assertTrue(shouldDecodeInspectNativeRegion(zoomScale = 9f, nativeScale = 10f))
        assertTrue(shouldDecodeInspectNativeRegion(zoomScale = 10f, nativeScale = 10f))
        assertTrue(shouldDecodeInspectNativeRegion(zoomScale = 20f, nativeScale = 10f))
        // Small sources whose native scale is below Fit.
        assertTrue(shouldDecodeInspectNativeRegion(zoomScale = 1f, nativeScale = 0.556f))
    }

    @Test
    fun `unknown or invalid scales never decode`() {
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 10f, nativeScale = null))
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 10f, nativeScale = Float.NaN))
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = 10f, nativeScale = 0f))
        assertFalse(shouldDecodeInspectNativeRegion(zoomScale = Float.POSITIVE_INFINITY, nativeScale = 10f))
    }

    @Test
    fun `active gestures suppress the decode region until the view settles`() {
        assertNull(resolveInspectDecodeRegion(region, isGestureActive = true, zoomScale = 10f, nativeScale = 10f))
        assertEquals(
            region,
            resolveInspectDecodeRegion(region, isGestureActive = false, zoomScale = 10f, nativeScale = 10f),
        )
        assertNull(resolveInspectDecodeRegion(region, isGestureActive = false, zoomScale = 2f, nativeScale = 10f))
        assertNull(resolveInspectDecodeRegion(null, isGestureActive = false, zoomScale = 10f, nativeScale = 10f))
        assertEquals(120L, INSPECT_REGION_DECODE_SETTLE_MS)
    }

    @Test
    fun `nearest neighbour filtering is only used when magnifying native pixels`() {
        assertTrue(shouldUseNearestNeighbourForInspectOverlay(zoomScale = 10f, nativeScale = 10f))
        assertTrue(shouldUseNearestNeighbourForInspectOverlay(zoomScale = 15f, nativeScale = 10f))
        assertFalse(shouldUseNearestNeighbourForInspectOverlay(zoomScale = 9.2f, nativeScale = 10f))
        assertFalse(shouldUseNearestNeighbourForInspectOverlay(zoomScale = 10f, nativeScale = null))
    }
}
