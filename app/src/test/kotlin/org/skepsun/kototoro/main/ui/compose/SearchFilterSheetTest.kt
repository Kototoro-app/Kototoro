package org.skepsun.kototoro.main.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SearchFilterSheetTest {

    @Test
    fun `content-hugging sheet dismisses when dragged past positional threshold`() {
        assertEquals(
            ContentHuggingSheetAnchor.Hidden,
            resolveContentHuggingSheetTarget(
                offsetPx = 120f,
                sheetHeightPx = 500f,
                velocityYPxPerSec = 0f,
                positionalThresholdPx = 96f,
                velocityThresholdPxPerSec = 96f,
            ),
        )
    }

    @Test
    fun `content-hugging sheet snaps back when dragged less than positional threshold`() {
        assertEquals(
            ContentHuggingSheetAnchor.Expanded,
            resolveContentHuggingSheetTarget(
                offsetPx = 40f,
                sheetHeightPx = 500f,
                velocityYPxPerSec = 0f,
                positionalThresholdPx = 96f,
                velocityThresholdPxPerSec = 96f,
            ),
        )
    }

    @Test
    fun `downward flick dismisses even on short drag and upward flick keeps expanded`() {
        assertEquals(
            ContentHuggingSheetAnchor.Hidden,
            resolveContentHuggingSheetTarget(
                offsetPx = 20f,
                sheetHeightPx = 500f,
                velocityYPxPerSec = 250f,
                positionalThresholdPx = 96f,
                velocityThresholdPxPerSec = 96f,
            ),
        )
        assertEquals(
            ContentHuggingSheetAnchor.Expanded,
            resolveContentHuggingSheetTarget(
                offsetPx = 220f,
                sheetHeightPx = 500f,
                velocityYPxPerSec = -250f,
                positionalThresholdPx = 96f,
                velocityThresholdPxPerSec = 96f,
            ),
        )
    }

    @Test
    fun `unmeasured sheet stays expanded and scrim alpha stays zero`() {
        assertEquals(
            ContentHuggingSheetAnchor.Expanded,
            resolveContentHuggingSheetTarget(
                offsetPx = 100f,
                sheetHeightPx = 0f,
                velocityYPxPerSec = 500f,
                positionalThresholdPx = 96f,
                velocityThresholdPxPerSec = 96f,
            ),
        )
        assertEquals(0f, contentHuggingSheetScrimAlpha(offsetPx = 0f, sheetHeightPx = 0f, maxScrimAlpha = 0.42f))
    }

    @Test
    fun `scrim alpha tracks drag progress linearly and clamps at bounds`() {
        assertEquals(0.42f, contentHuggingSheetScrimAlpha(offsetPx = 0f, sheetHeightPx = 400f, maxScrimAlpha = 0.42f), 1e-5f)
        assertEquals(0.21f, contentHuggingSheetScrimAlpha(offsetPx = 200f, sheetHeightPx = 400f, maxScrimAlpha = 0.42f), 1e-5f)
        assertEquals(0f, contentHuggingSheetScrimAlpha(offsetPx = 400f, sheetHeightPx = 400f, maxScrimAlpha = 0.42f), 1e-5f)
        assertEquals(0.42f, contentHuggingSheetScrimAlpha(offsetPx = -20f, sheetHeightPx = 400f, maxScrimAlpha = 0.42f), 1e-5f)
        assertEquals(0f, contentHuggingSheetScrimAlpha(offsetPx = 600f, sheetHeightPx = 400f, maxScrimAlpha = 0.42f), 1e-5f)
    }
}
