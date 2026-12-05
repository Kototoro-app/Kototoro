package org.skepsun.kototoro.reader.ui.colorfilter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderComparisonGeometryTest {

    @Test
    fun `auto selects slider on Fold 7 cover width and split-screen`() {
        assertEquals(
            EffectiveComparisonMode.SLIDER,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.AUTO,
                availableWidthDp = 359f,
                availableHeightDp = 320f,
                imageAspectRatio = 1725f / 2475f,
            ),
        )
        assertEquals(
            EffectiveComparisonMode.SLIDER,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.AUTO,
                availableWidthDp = 420f,
                availableHeightDp = 400f,
                imageAspectRatio = 1725f / 2475f,
            ),
        )
    }

    @Test
    fun `auto selects side by side on Fold 7 inner width when space supports two full pages`() {
        assertEquals(
            EffectiveComparisonMode.SIDE_BY_SIDE,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.AUTO,
                availableWidthDp = 697f,
                availableHeightDp = 380f,
                imageAspectRatio = 1725f / 2475f,
            ),
        )
        assertEquals(
            EffectiveComparisonMode.SIDE_BY_SIDE,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.AUTO,
                availableWidthDp = 697f,
                availableHeightDp = 380f,
                imageAspectRatio = 3200f / 2200f,
            ),
        )
    }

    @Test
    fun `auto keeps slider for wide spread on medium width`() {
        assertEquals(
            EffectiveComparisonMode.SLIDER,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.AUTO,
                availableWidthDp = 520f,
                availableHeightDp = 340f,
                imageAspectRatio = 3200f / 2200f,
            ),
        )
    }

    @Test
    fun `explicit slider and side by side overrides are always respected`() {
        assertEquals(
            EffectiveComparisonMode.SIDE_BY_SIDE,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.SIDE_BY_SIDE,
                availableWidthDp = 320f,
                availableHeightDp = 240f,
            ),
        )
        assertEquals(
            EffectiveComparisonMode.SLIDER,
            resolveEffectiveComparisonMode(
                requested = ReaderComparisonMode.SLIDER,
                availableWidthDp = 760f,
                availableHeightDp = 500f,
            ),
        )
    }

    @Test
    fun `computeFitImageRect keeps all four corners inside bounds and preserves aspect ratio`() {
        val cases = listOf(
            Pair(1725f, 2475f), // portrait
            Pair(3200f, 2200f), // wide spread
            Pair(1080f, 4200f), // tall strip
            Pair(1200f, 1200f), // square
        )
        for ((imgW, imgH) in cases) {
            val rect = computeFitImageRect(
                containerWidth = 700f,
                containerHeight = 400f,
                imageWidth = imgW,
                imageHeight = imgH,
            )
            assertTrue(rect.left >= -0.01f, "left ${rect.left} < 0")
            assertTrue(rect.top >= -0.01f, "top ${rect.top} < 0")
            assertTrue(rect.right <= 700.01f, "right ${rect.right} > 700")
            assertTrue(rect.bottom <= 400.01f, "bottom ${rect.bottom} > 400")
            assertEquals(imgW / imgH, rect.width / rect.height, 0.001f)
        }
    }

    @Test
    fun `two-pane display layout only activates on wide slider layouts`() {
        assertTrue(shouldUseTwoPaneDisplayLayout(749f, 520f, EffectiveComparisonMode.SLIDER))
        assertFalse(shouldUseTwoPaneDisplayLayout(749f, 520f, EffectiveComparisonMode.SIDE_BY_SIDE))
        assertFalse(shouldUseTwoPaneDisplayLayout(411f, 700f, EffectiveComparisonMode.SLIDER))
        assertFalse(shouldUseTwoPaneDisplayLayout(749f, 360f, EffectiveComparisonMode.SLIDER))
    }

    @Test
    fun `inspect native 1 to 1 scale supports small sources smaller than fit`() {
        // 600px source fitted to 1080px cover width -> 1:1 native scale is 600/1080 (~0.556x Fit)
        val nativeScale = computeInspectNativeScale(sourceWidthPx = 600f, fitWidthPx = 1080f)!!
        assertEquals(600f / 1080f, nativeScale, 0.001f)
        assertFalse(isInspectAtNativeScale(zoomScale = 1f, nativeScale = nativeScale))
        assertEquals(nativeScale, resolveInspectToggleTargetScale(zoomScale = 1f, nativeScale = nativeScale), 0.001f)
        assertTrue(isInspectAtNativeScale(zoomScale = nativeScale, nativeScale = nativeScale))
        assertEquals(1f, resolveInspectToggleTargetScale(zoomScale = nativeScale, nativeScale = nativeScale), 0.001f)
        assertEquals(180, computeInspectNativePercent(fitWidthPx = 1080f, zoomScale = 1f, sourceWidthPx = 600f))
        assertEquals(100, computeInspectNativePercent(fitWidthPx = 1080f, zoomScale = nativeScale, sourceWidthPx = 600f))
        // At 1:1 on a small source (600px inside 1080px viewport), pan bounds are zero.
        val (maxX, maxY) = computeInspectPanBounds(
            fitWidthPx = 1080f,
            fitHeightPx = 1620f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 2520f,
            zoomScale = nativeScale,
        )
        assertEquals(0f, maxX, 0.001f)
        assertEquals(0f, maxY, 0.001f)
    }

    @Test
    fun `inspect native 1 to 1 scale supports large sources larger than fit`() {
        val nativeScale = computeInspectNativeScale(sourceWidthPx = 1725f, fitWidthPx = 1080f)!!
        assertEquals(1725f / 1080f, nativeScale, 0.001f)
        assertFalse(isInspectAtNativeScale(zoomScale = 1f, nativeScale = nativeScale))
        assertEquals(nativeScale, resolveInspectToggleTargetScale(zoomScale = 1f, nativeScale = nativeScale), 0.001f)
        assertEquals(63, computeInspectNativePercent(fitWidthPx = 1080f, zoomScale = 1f, sourceWidthPx = 1725f))
        assertEquals(100, computeInspectNativePercent(fitWidthPx = 1080f, zoomScale = nativeScale, sourceWidthPx = 1725f))
        val (maxX, maxY) = computeInspectPanBounds(
            fitWidthPx = 1080f,
            fitHeightPx = 1550f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 2520f,
            zoomScale = nativeScale,
        )
        assertEquals((1725f - 1080f) / 2f, maxX, 1f)
        assertEquals(0f, maxY, 0.001f)
    }

    @Test
    fun `inspect native scale stays unclamped for tall webtoon strips and tiny sources and never mislabels clamped zoom as 1 to 1`() {
        // Tall webtoon strip: 1000 px wide fitted by height to 100 px -> true native scale is 10x (> 8x)
        val tallNative = computeInspectNativeScale(sourceWidthPx = 1000f, fitWidthPx = 100f)!!
        assertEquals(10f, tallNative, 0.001f)
        val (tallMin, tallMax) = computeInspectZoomBounds(tallNative)
        assertTrue(tallMax >= tallNative, "Zoom envelope must include 10x native scale (max=$tallMax)")
        val tallTarget = resolveInspectToggleTargetScale(1f, tallNative, tallMin, tallMax)
        assertEquals(10f, tallTarget, 0.001f)
        assertEquals(100, computeInspectNativePercent(100f, tallTarget, 1000f))
        assertTrue(isInspectTrueNative(tallTarget, tallNative, 100f, 1000f, isNativeResolutionLoaded = true))
        // Downsampled preview must never be reported as true 1:1 even at 100% scale.
        assertFalse(isInspectTrueNative(tallTarget, tallNative, 100f, 1000f, isNativeResolutionLoaded = false))

        // Tiny image: 50 px wide fitted to 1000 px -> true native scale is 0.05x (< 0.1x)
        val tinyNative = computeInspectNativeScale(sourceWidthPx = 50f, fitWidthPx = 1000f)!!
        assertEquals(0.05f, tinyNative, 0.001f)
        val (tinyMin, tinyMax) = computeInspectZoomBounds(tinyNative)
        assertTrue(tinyMin <= tinyNative, "Zoom envelope must include 0.05x native scale (min=$tinyMin)")
        val tinyTarget = resolveInspectToggleTargetScale(1f, tinyNative, tinyMin, tinyMax)
        assertEquals(0.05f, tinyTarget, 0.001f)
        assertEquals(100, computeInspectNativePercent(1000f, tinyTarget, 50f))
        assertTrue(isInspectTrueNative(tinyTarget, tinyNative, 1000f, 50f, isNativeResolutionLoaded = true))

        // Pathological strip exceeding MAX_INSPECT_ZOOM_SCALE (64x): clamped scale must NOT report true 1:1.
        val extremeNative = computeInspectNativeScale(sourceWidthPx = 1000f, fitWidthPx = 10f)!!
        assertEquals(100f, extremeNative, 0.001f)
        val (extMin, extMax) = computeInspectZoomBounds(extremeNative)
        val clampedTarget = resolveInspectToggleTargetScale(1f, extremeNative, extMin, extMax)
        assertEquals(MAX_INSPECT_ZOOM_SCALE, clampedTarget, 0.001f)
        assertEquals(64, computeInspectNativePercent(10f, clampedTarget, 1000f))
        assertFalse(isInspectTrueNative(clampedTarget, extremeNative, 10f, 1000f, isNativeResolutionLoaded = true))
    }

    @Test
    fun `computeInspectVisibleSourceRegion isolates bounded viewport window for tall strips at 1 to 1`() {
        val fit = computeFitImageRect(
            containerWidth = 1080f,
            containerHeight = 2000f,
            imageWidth = 1200f,
            imageHeight = 5000f,
        )
        val nativeScale = computeInspectNativeScale(1200f, fit.width)!!
        val region = computeInspectVisibleSourceRegion(
            sourceWidthPx = 1200,
            sourceHeightPx = 5000,
            fitRect = fit,
            viewportWidthPx = 1080f,
            viewportHeightPx = 2000f,
            zoomScale = nativeScale,
            panOffsetX = 0f,
            panOffsetY = 0f,
            padSourcePx = 0,
        )!!
        // At 1:1 centered on 1080x2000 viewport, visible region is centered 1080x2000 out of 1200x5000.
        assertEquals(60, region.leftPx)
        assertEquals(1140, region.rightPx)
        assertEquals(1500, region.topPx)
        assertEquals(3500, region.bottomPx)
        assertEquals(1080f, region.screenWidthPx, 1f)
        assertEquals(2000f, region.screenHeightPx, 1f)
    }
}
